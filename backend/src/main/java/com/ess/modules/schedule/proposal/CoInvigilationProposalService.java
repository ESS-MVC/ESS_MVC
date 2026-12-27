package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.student.service.StudentScheduleCache;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import static com.ess.modules.schedule.proposal.CoInvigilationProposal.Status.*;

@Service
@RequiredArgsConstructor
public class CoInvigilationProposalService {
    private static final List<CoInvigilationProposal.Status> OPEN = List.of(PENDING_PEER,PENDING_OFFICER);
    private final CoInvigilationProposalRepository proposals;
    private final ExamSessionRepository sessions;
    private final ExamScheduleRepository schedules;
    private final InvigilatorRepository invigilators;
    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final ScheduleTimeBlockService timeBlocks;
    private final LifecycleSuccessAuditWriter audit;
    private final StudentScheduleCache studentCache;
    private final ObjectProvider<CoProposalApplication> application;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;

    @PreAuthorize("hasRole('TEACHER')")
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public CoInvigilationProposal submit(Long sessionId, Long nomineeId, String reason) {
        timeBlocks.lockForMutation(); // global gate FIRST, even before principal lookup
        long requester = teacherId();
        String why=requiredText(reason);
        ExamSession session=lockDraft(sessionId);
        CoProposalFacts facts=facts(session);
        if (facts.directId()!=requester) throw denied();
        requireNominee(session,facts,nomineeId);
        validateIfIntegrated(session,facts.directId(),nomineeId);
        // Parent and session lock serialise all proposals for this session.
        if (proposals.existsByExamSessionIdAndStatusIn(sessionId,OPEN)) throw conflict("Ca này đã có đề xuất đồng coi đang xử lý.");
        var proposal=proposals.save(CoInvigilationProposal.builder()
                .examSessionId(sessionId).requestedByInvigilatorId(requester).proposedInvigilatorId(nomineeId)
                .sessionStateHash(facts.fingerprint(session)).status(PENDING_PEER).reason(why).createdAt(LocalDateTime.now()).build());
        audit.recordDiff("CO_PROPOSAL_CREATE","co_invigilation_proposals#"+proposal.getId(),Map.of(),state(proposal));
        return proposal;
    }

    @PreAuthorize("hasRole('TEACHER')")
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public CoInvigilationProposal.Status peerDecision(Long id,boolean accept,String note) {
        timeBlocks.lockForMutation(); // global gate FIRST, even before principal lookup
        long actor=teacherId();
        LockedRoute route=lockProposal(id);
        var p=route.proposal();
        if (!Objects.equals(p.getProposedInvigilatorId(),actor)) throw denied();
        if (p.getStatus()!=PENDING_PEER) throw conflict("Đề xuất không còn chờ xác nhận.");
        if (!accept) return change(p,REJECTED,requiredText(note),"CO_PROPOSAL_PEER_REJECT");
        if (stale(route)) return change(p,STALE,"Ca thi hoặc phân công giảng dạy đã thay đổi.","CO_PROPOSAL_STALE");
        requireNominee(route.session(),facts(route.session()),actor);
        validateIfIntegrated(route.session(),p.getRequestedByInvigilatorId(),actor);
        var previous=state(p);
        p.setPeerConfirmedAt(LocalDateTime.now());
        return changeFrom(p,PENDING_OFFICER,null,"CO_PROPOSAL_PEER_CONFIRM",previous);
    }

    @PreAuthorize("hasRole('TEACHER')")
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public CoInvigilationProposal.Status cancel(Long id,String note) {
        timeBlocks.lockForMutation(); // global gate FIRST, even before principal lookup
        long actor=teacherId();
        var p=lockProposal(id).proposal();
        if (!Objects.equals(p.getRequestedByInvigilatorId(),actor)) throw denied();
        if (!OPEN.contains(p.getStatus())) throw conflict("Đề xuất đã kết thúc.");
        return change(p,CANCELLED,requiredText(note),"CO_PROPOSAL_CANCEL");
    }

    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Transactional(isolation=Isolation.READ_COMMITTED,rollbackFor=Exception.class)
    public CoInvigilationProposal.Status review(Long id,boolean approve,String note) {
        timeBlocks.lockForMutation(); // global gate FIRST, even before principal lookup
        Long reviewer=users.findByUsername(principal()).map(u->u.getId()).orElseThrow(CoInvigilationProposalService::denied);
        LockedRoute route=lockProposal(id);
        var p=route.proposal();
        if (p.getStatus()!=PENDING_OFFICER || p.getPeerConfirmedAt()==null) throw conflict("Đề xuất chưa được người đồng coi xác nhận.");
        if (approve && stale(route)) return change(p,STALE,"Ca thi hoặc phân công giảng dạy đã thay đổi.","CO_PROPOSAL_STALE");
        if (!approve) {
            var previous=state(p);
            p.setReviewedByUserId(reviewer);p.setReviewedAt(LocalDateTime.now());
            return changeFrom(p,REJECTED,requiredText(note),"CO_PROPOSAL_OFFICER_REJECT",previous);
        }
        CoProposalApplication mutation=application.getIfAvailable();
        if (mutation==null) throw conflict("Chưa tích hợp kiểm tra toàn bộ HC cho đề xuất; không thay đổi phân công.");
        ExamSession session=route.session();
        CoProposalFacts facts=facts(session);
        if (facts.directId()!=p.getRequestedByInvigilatorId()) throw conflict("Mất giảng viên trực tiếp.");
        requireNominee(session,facts,p.getProposedInvigilatorId());
        List<Long> before=CoProposalFacts.roster(session);
        // The shared authoritative mutation must revalidate all constraints, use the
        // same transaction and resource locks, and never route via withdrawal approval.
        mutation.applyLocked(session,facts.directId(),p.getProposedInvigilatorId());
        facts.requireRoster(session);
        List<Long> expected=List.of(facts.directId(),p.getProposedInvigilatorId()).stream().sorted().toList();
        if (!CoProposalFacts.roster(session).equals(expected)) throw conflict("Sai danh sách giám thị sau khi áp dụng; đã từ chối.");
        sessions.saveAndFlush(session);
        var previousProposal=state(p);
        p.setReviewedByUserId(reviewer);p.setReviewedAt(LocalDateTime.now());p.setAppliedAt(LocalDateTime.now());
        audit.recordDiff("CO_PROPOSAL_ROSTER","exam_sessions#"+session.getId(),before,expected);
        studentCache.evictAfterCommit();
        return changeFrom(p,APPLIED,optionalText(note),"CO_PROPOSAL_APPLY",previousProposal);
    }

    @PreAuthorize("hasRole('TEACHER')")
    @Transactional(readOnly=true)
    public List<CoInvigilationProposal> myProposals() {
        long actor=teacherId();
        return proposals.findTop200ByRequestedByInvigilatorIdOrProposedInvigilatorIdOrderByCreatedAtDesc(actor,actor);
    }

    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Transactional(readOnly=true)
    public List<CoInvigilationProposal> officerProposals() { return proposals.findTop200ByOrderByCreatedAtDesc(); }

    @PreAuthorize("hasRole('TEACHER')")
    @Transactional(readOnly=true)
    public long myInvigilatorId() { return teacherId(); }

    public boolean approvalHookPresent() { return application.getIfAvailable()!=null; }

    /**
     * Integration hook: call from existing draft deletion before removing the
     * already-locked session, in the same transaction and with no cascading loss.
     */
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void beforeDeleteLockedDraftSession(ExamSession session) {
        if (session.getExamSchedule()==null || session.getExamSchedule().isLocked()
                || !"DRAFT".equalsIgnoreCase(session.getExamSchedule().getStatus())) throw conflict("Chỉ dọn đề xuất khi xóa ca nháp được phép.");
        var rows=proposals.lockBySession(session.getId());
        for (var p: rows) {
            if (OPEN.contains(p.getStatus())) change(p,CANCELLED,"Ca nháp bị xóa.","CO_PROPOSAL_CANCEL");
            audit.recordDiff("CO_PROPOSAL_DRAFT_DELETE","co_invigilation_proposals#"+p.getId(),state(p),Map.of("deleted",true));
            proposals.delete(p);
        }
        proposals.flush();
    }

    /** Already holds shared gate, parent and session locks; keeps history on archive/submission. */
    @Transactional(propagation=Propagation.MANDATORY,rollbackFor=Exception.class)
    public void beforeCloseLockedDraftSession(ExamSession session,String resultingState) {
        if (session.getExamSchedule()==null || session.getExamSchedule().isLocked()
                || !"DRAFT".equalsIgnoreCase(session.getExamSchedule().getStatus())
                || (!"ARCHIVED".equals(resultingState) && !"PENDING_APPROVAL".equals(resultingState))) {
            throw conflict("Chỉ đóng đề xuất khi phương án nháp thực sự chuyển sang chỉ đọc.");
        }
        for (var p:proposals.lockBySession(session.getId())) {
            if (OPEN.contains(p.getStatus())) change(p,STALE,
                    "Phương án nháp chuyển sang "+resultingState+".","CO_PROPOSAL_STALE");
        }
        proposals.flush();
    }

    private record LockedRoute(ExamSession session,CoInvigilationProposal proposal) {}
    private LockedRoute lockProposal(Long id) {
        Long sessionId=proposals.findSessionRoute(id).orElseThrow(()->new BusinessException(404,"Không tìm thấy đề xuất."));
        ExamSession session=lockDraft(sessionId);
        var p=proposals.lockById(id).orElseThrow(()->new BusinessException(404,"Không tìm thấy đề xuất."));
        if (!Objects.equals(p.getExamSessionId(),sessionId)) throw conflict("Ca thi đã thay đổi.");
        return new LockedRoute(session,p);
    }
    private ExamSession lockDraft(Long id) {
        if (id==null) throw conflict("Thiếu mã ca thi.");
        Long parent=sessions.findScheduleIdBySessionId(id).orElseThrow(()->new BusinessException(404,"Không tìm thấy ca thi."));
        var locked=schedules.lockPublicationState(parent).orElseThrow(()->conflict("Lịch thi đã thay đổi."));
        if (!"DRAFT".equals(locked.getStatus()) || locked.getLockedFlag()==null || locked.getLockedFlag().intValue()!=0)
            throw conflict("Đề xuất chỉ áp dụng với lịch nháp chưa khóa.");
        var session=sessions.findByIdForUpdate(id).orElseThrow(()->conflict("Ca thi đã thay đổi."));
        if (!SectionScheduleGuard.isSectionPolicy(session.getExamSchedule()) || !Objects.equals(session.getExamSchedule().getId(),parent)
                || session.getExamDate()==null || session.getExamDate().isBefore(LocalDate.now()))
            throw conflict("Ca thi không còn đủ điều kiện.");
        return session;
    }
    private CoProposalFacts facts(ExamSession session) {
        return facts(session,true);
    }
    CoProposalFacts readFactsForSelection(ExamSession session) { return facts(session,false); }
    private CoProposalFacts facts(ExamSession session, boolean lock) {
        var rows=jdbc.query("""
            SELECT s.course_section_id,s.direct_teacher_id_snapshot,s.responsible_department_id_snapshot,
              s.teaching_revision_snapshot,s.organizing_faculty_id_snapshot,c.teaching_revision,
              c.subject_id,c.term_code,c.active,c.organizing_faculty_id
            FROM exam_sessions s JOIN course_sections c ON c.id=s.course_section_id
            WHERE s.id=?
            """+(lock ? " FOR UPDATE" : ""),(rs,n)->new Object[]{rs.getObject(1),rs.getObject(2),rs.getObject(3),rs.getObject(4),rs.getObject(5),
                      rs.getObject(6),rs.getObject(7),rs.getString(8),rs.getBoolean(9),rs.getObject(10)},session.getId());
        if (rows.size()!=1) throw conflict("Ca chưa có minh chứng phân công giảng dạy.");
        Object[] r=rows.getFirst(); long section=positive(r[0]),direct=positive(r[1]),dept=positive(r[2]),
                revision=positive(r[3]),faculty=positive(r[4]);
        if (revision!=positive(r[5]) || session.getSubject()==null || !Objects.equals(session.getSubject().getId(),positive(r[6]))
                || !Objects.equals(session.getExamSchedule().getAcademicTerm(),r[7]) || !Boolean.TRUE.equals(r[8])
                || faculty!=positive(r[9]) || !Objects.equals(session.getSubject().getResponsibleDepartmentId(),dept))
            throw conflict("Thông tin lớp hoặc bộ môn đã thay đổi.");
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM course_teaching_assignments WHERE section_id=? AND invigilator_id=?",
                Integer.class,section,direct);
        if (count==null || count!=1) throw conflict("Không còn phân công giảng viên trực tiếp.");
        var result=sectionMutation == null
                ? new CoProposalFacts(section,direct,dept,revision)
                : new CoProposalFacts(section,direct,dept,revision,sectionMutation.actualClockFingerprint(session));
        result.requireRoster(session);return result;
    }
    private static long positive(Object value) {
        if (!(value instanceof Number n) || n.longValue()<=0) throw conflict("Ca chưa đủ dữ liệu minh chứng.");
        return n.longValue();
    }
    private void requireNominee(ExamSession session,CoProposalFacts facts,Long nominee) {
        Invigilator candidate=nominee==null ? null : invigilators.findById(nominee).orElse(null);
        if (candidate==null || !candidate.isActive() || !Objects.equals(candidate.getDepartmentId(),facts.departmentId())
                || CoProposalFacts.roster(session).contains(nominee)) throw conflict("Người đồng coi phải đang hoạt động, đúng bộ môn và chưa nằm trong ca.");
    }
    private void validateIfIntegrated(ExamSession session,long direct,long nominee) {
        CoProposalApplication mutation=application.getIfAvailable();
        if (mutation!=null) mutation.validateLocked(session,direct,nominee);
    }
    private boolean stale(LockedRoute r) {
        try {return !r.proposal().getSessionStateHash().equals(facts(r.session()).fingerprint(r.session()));}
        catch (BusinessException ignored) {return true;}
    }
    private CoInvigilationProposal.Status change(CoInvigilationProposal p,CoInvigilationProposal.Status to,String note,String action) {
        return changeFrom(p,to,note,action,state(p));
    }
    private CoInvigilationProposal.Status changeFrom(CoInvigilationProposal p,CoInvigilationProposal.Status to,String note,String action,Map<String,Object> before) {
        p.setStatus(to);p.setDecisionNote(note);
        proposals.save(p);audit.recordDiff(action,"co_invigilation_proposals#"+p.getId(),before,state(p));return to;
    }
    private static Map<String,Object> state(CoInvigilationProposal p) {
        Map<String,Object> values=new LinkedHashMap<>();
        values.put("status",p.getStatus().name()); values.put("sessionId",p.getExamSessionId());
        values.put("requester",p.getRequestedByInvigilatorId());values.put("nominee",p.getProposedInvigilatorId());
        values.put("reason",p.getReason());values.put("peerConfirmedAt",p.getPeerConfirmedAt());
        values.put("reviewedBy",p.getReviewedByUserId());values.put("reviewedAt",p.getReviewedAt());
        values.put("appliedAt",p.getAppliedAt());values.put("createdAt",p.getCreatedAt());values.put("decisionNote",p.getDecisionNote());values.put("stateHash",p.getSessionStateHash());
        return values;
    }
    private long teacherId() {
        var teacher=invigilators.findByTeacherCode(principal().strip().toUpperCase(Locale.ROOT)).orElseThrow(CoInvigilationProposalService::denied);
        if (!teacher.isActive()) throw denied();
        return teacher.getId();
    }
    private static String principal() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if (auth==null || !auth.isAuthenticated()) throw denied();
        return auth.getName();
    }
    private static String requiredText(String note) {
        String result=optionalText(note);if (result==null) throw new BusinessException(400,"Vui lòng nhập lý do.");return result;
    }
    private static String optionalText(String note) {
        if (note==null || note.isBlank()) return null;
        String text=note.strip();
        if (text.codePointCount(0,text.length())>500) throw new BusinessException(400,"Tối đa 500 ký tự.");
        return text;
    }
    private static BusinessException conflict(String text) {return new BusinessException(409,text);}
    private static BusinessException denied() {return new BusinessException(403,"Bạn không có quyền xử lý đề xuất này.");}
}
