package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

import static com.ess.modules.schedule.proposal.CoInvigilationProposal.Status.PENDING_OFFICER;
import static com.ess.modules.schedule.proposal.CoInvigilationProposal.Status.PENDING_PEER;

/** Read-only, teacher-scoped selection. Options are only advisory; submit/peer/review revalidate under locks. */
@Service
@RequiredArgsConstructor
public class CoProposalSelectionService {
    private final CoInvigilationProposalService workflow;
    private final ExamSessionRepository sessions;
    private final CoInvigilationProposalRepository proposals;
    private final InvigilatorRepository invigilators;
    private final ReplacementCandidateService availability;
    private final JdbcTemplate jdbc;

    public record SessionChoice(Long id,String term,String subjectCode,String subjectName,
                                String sectionCode,LocalDate date,int slot,String roomCode) {}
    public record NomineeChoice(Long id,String code,String name) {}
    public record Selection(List<SessionChoice> sessions,SessionChoice selected,List<NomineeChoice> nominees,
                            boolean hookReady,boolean staleSelection) {}
    private record ValidSession(ExamSession entity,CoProposalFacts facts,SessionChoice choice) {}

    @Transactional(readOnly=true)
    @PreAuthorize("hasRole('TEACHER')")
    public Selection mySelection(Long requestedSessionId) {
        long owner=workflow.myInvigilatorId(); // never accept a teacher ID from request
        boolean ready=workflow.approvalHookPresent();
        List<ValidSession> valid=new ArrayList<>();
        for (var s:sessions.findByInvigilatorId(owner)) {
            if (!ownDraft(s,owner)) continue;
            try {
                var facts=workflow.readFactsForSelection(s);
                if (facts.directId()!=owner || proposals.existsByExamSessionIdAndStatusIn(s.getId(),
                        List.of(PENDING_PEER,PENDING_OFFICER))) continue;
                String section=jdbc.queryForObject("SELECT course_class_code FROM course_sections WHERE id=?",
                        String.class,facts.sectionId());
                if (section==null || section.isBlank()) continue;
                valid.add(new ValidSession(s,facts,new SessionChoice(s.getId(),s.getExamSchedule().getAcademicTerm(),
                        s.getSubject().getSubjectCode(),s.getSubject().getSubjectName(),section,s.getExamDate(),
                        s.getTimeSlot(),s.getRoom().getRoomCode())));
            } catch (BusinessException invalid) {
                // Invalid facts are omitted, not disclosed; unrelated sessions are never queried for details.
            }
        }
        var choices=valid.stream().map(ValidSession::choice).toList();
        ValidSession selected=requestedSessionId==null
                ? (valid.isEmpty()?null:valid.getFirst())
                : valid.stream().filter(s->Objects.equals(s.choice().id(),requestedSessionId)).findFirst().orElse(null);
        var nominees=ready && selected!=null?nominees(selected):List.<NomineeChoice>of();
        return new Selection(choices,selected==null?null:selected.choice(),nominees,ready,
                requestedSessionId!=null && selected==null);
    }

    public record HistoryLabel(String sessionLabel,String requesterLabel,String nomineeLabel) {}
    public record History(List<CoInvigilationProposal> rows,Map<Long,HistoryLabel> labels) {}

    @Transactional(readOnly=true)
    @PreAuthorize("hasRole('TEACHER')")
    public History myHistory() { return describe(workflow.myProposals()); }

    @Transactional(readOnly=true)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public History officerHistory() { return describe(workflow.officerProposals()); }

    private History describe(List<CoInvigilationProposal> rows) {
        var peopleIds=new HashSet<Long>();
        rows.forEach(r->{peopleIds.add(r.getRequestedByInvigilatorId());peopleIds.add(r.getProposedInvigilatorId());});
        Map<Long,Invigilator> people=new HashMap<>();
        invigilators.findAllById(peopleIds).forEach(i->people.put(i.getId(),i));
        Map<Long,ExamSession> sessionMap=new HashMap<>();
        sessions.findAllById(rows.stream().map(CoInvigilationProposal::getExamSessionId).distinct().toList())
                .forEach(i->sessionMap.put(i.getId(),i));
        Map<Long,HistoryLabel> labels=new LinkedHashMap<>();
        for (var r:rows) {
            ExamSession x=sessionMap.get(r.getExamSessionId());
            String label=x==null ? "Ca #"+r.getExamSessionId() : x.getSubject().getSubjectCode()+" - "+x.getSubject().getSubjectName()
                    +" | "+x.getExamSchedule().getAcademicTerm()+" | "+x.getExamDate()+" | Ca "+x.getTimeSlot()
                    +" | "+x.getRoom().getRoomCode();
            labels.put(r.getId(),new HistoryLabel(label,person(people,r.getRequestedByInvigilatorId()),
                    person(people,r.getProposedInvigilatorId())));
        }
        return new History(rows,Map.copyOf(labels));
    }

    private static String person(Map<Long,Invigilator> people,Long id) {
        var p=people.get(id);
        return p==null ? "Giảng viên #"+id : p.getTeacherCode()+" - "+p.getFullName();
    }

    static boolean ownDraft(ExamSession s,long owner) {
        return s!=null && s.getId()!=null && Objects.equals(s.getDirectTeacherIdSnapshot(),owner)
                && s.getExamSchedule()!=null && SectionScheduleGuard.isSectionPolicy(s.getExamSchedule())
                && "DRAFT".equals(s.getExamSchedule().getStatus()) && !s.getExamSchedule().isLocked()
                && s.getExamDate()!=null && !s.getExamDate().isBefore(LocalDate.now())
                && s.getInvigilators()!=null && s.getInvigilators().stream()
                        .anyMatch(i->i!=null && Objects.equals(i.getId(),owner));
    }

    private List<NomineeChoice> nominees(ValidSession selected) {
        ExamSession session=selected.entity();
        var existing=CoProposalFacts.roster(session);
        Invigilator leaving=session.getInvigilators().stream()
                .filter(i->!Objects.equals(i.getId(),selected.facts().directId())).findFirst().orElse(null);
        if (leaving==null) return List.of();
        // Limit the DB result to the responsible department; only display code/name, never contact or duty details.
        return invigilators.findByDepartmentIdAndIsActiveTrue(selected.facts().departmentId()).stream()
                .filter(i->i.getId()!=null && i.isActive() && Objects.equals(i.getDepartmentId(),selected.facts().departmentId())
                        && !existing.contains(i.getId()))
                .filter(i->availability.isEligibleForSession(i,session,leaving))
                .sorted(Comparator.comparing(Invigilator::getFullName,Comparator.nullsLast(String::compareTo))
                        .thenComparing(Invigilator::getTeacherCode))
                .map(i->new NomineeChoice(i.getId(),i.getTeacherCode(),i.getFullName())).toList();
    }
}
