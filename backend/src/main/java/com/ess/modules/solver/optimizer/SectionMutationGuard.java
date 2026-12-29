package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.TimeframePolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.service.ExamBusyTimeSnapshot;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.*;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.section.CourseSectionService;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.*;
import java.util.*;

/**
 * All V2 writers need the same stable gate BEFORE any ordinary reads and resource/section locks.
 * Activation remains off until legacy data writers and durable solver/publication hooks are integrated and tested.
 */
@Component
@RequiredArgsConstructor
public class SectionMutationGuard {
    private final ScheduleTimeBlockService blocks;
    private final CourseSectionService sections;
    private final SectionAwarePlanningService planning;
    private final SubjectRepository subjects;
    private final ExamTimeframeConfigRepository timeframes;
    private final ExamScheduleSlotSnapshotRepository snapshots;
    private final ExamSessionRepository sessions;
    private final LecturerBusyTimeRepository busyTimes;
    private final HardConstraintValidator hard;
    private final TimeframePolicy timeframePolicy;

    @Value("${app.section-policy.mutation-ready:false}")
    private boolean mutationReady;
    @Value("${app.section-policy.enabled:false}") private boolean enabled;
    public boolean enabled() { return enabled; }

    @Transactional(propagation=Propagation.MANDATORY)
    public void lockBeforeReads() {
        if (!mutationReady) throw SectionDemandCompiler.bad("Chưa kích hoạt giao dịch liên mô-đun V2.");
        blocks.lockForMutation();
    }

    /** Solver finalization after heuristic: fresh READ_COMMITTED reads, not snapshot from search. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockAfterHeuristic() {
        if (!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                java.sql.Connection.TRANSACTION_READ_COMMITTED))
            throw SectionDemandCompiler.bad("Hoàn tất Solver V2 cần transaction READ_COMMITTED và đọc lại dữ liệu.");
        lockBeforeReads();
    }

    /** Caller has the shared lock; uses exact roster and actual slot time. No direct write. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void verifyCandidate(ExamSchedule schedule,List<ExamSession> projected,boolean requireWholeTerm) {
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        if (!SectionScheduleGuard.isSectionPolicy(schedule)) return;
        var request=scopeRequest(schedule,requireWholeTerm);
        var demands=planning.demand(request);
        // Fresh canonical snapshots; shared gate also prevents section insertion/roster phantoms
        // IF AND ONLY IF all data mutation paths participate in the same lock.
        var sectionIds=demands.stream().map(d->d.section().id()).distinct().sorted().toList();
        for (Long id:sectionIds) sections.lockSnapshot(id);
        demands=planning.demand(request);
        SectionScheduleGuard.requireComplete(schedule,demands,projected);

        var conflicts=hard.validateAll9HardConstraints(projected, ExamBusyTimeSnapshot.read(busyTimes),true);
        if (!conflicts.isEmpty()) throw SectionDemandCompiler.bad(conflicts.getFirst().getDescription());

        var from=schedule.getStartDate();
        var to=schedule.getEndDate();
        if (from==null||to==null||to.isBefore(from)) throw SectionDemandCompiler.bad("Thiếu khung kỳ thi.");
        var prior=planning.officialOccupancy(from.minusDays(1),to.plusDays(1),schedule.getId());
        var rules=blocks.readActive(from.atStartOfDay(),to.plusDays(2).atStartOfDay());
        var duty=new HashMap<Long,Integer>();
        prior.forEach(o->o.teachers().forEach(id->duty.merge(id,1,Integer::sum)));

        boolean historicalClock=schedule.getId()!=null && (SectionAwarePlanningService.effective(schedule)
                || "APPROVED".equalsIgnoreCase(schedule.getStatus()));
        if (historicalClock && !snapshots.existsByScheduleId(schedule.getId()))
            throw SectionDemandCompiler.bad("Lịch hiệu lực thiếu snapshot giờ thi; không thay bằng cấu hình hiện tại.");
        Map<Integer,ExamScheduleSlotSnapshot> clock=new HashMap<>();
        if(historicalClock) snapshots.findByScheduleIdOrderBySlotNumberAsc(schedule.getId())
                .forEach(s->clock.put(s.getSlotNumber(),s));
        var activeWindows=historicalClock ? List.<SectionCandidatePlanner.Window>of()
                : planning.windows(request,timeframes.findTopByOrderByIdDesc()
                    .orElseThrow(()->SectionDemandCompiler.bad("Thiếu khung giờ thực tế.")));
        for(var item:projected) {
            if (item.getExamDate()==null||item.getExamDate().isBefore(from)||item.getExamDate().isAfter(to)
                    ||item.getRoom()==null||!item.getRoom().isActive()
                    ||!com.ess.common.util.ExamDurationPolicy.allowed(item.getDurationMinutes())
                    ||item.getSubject()==null||item.getSubject().getDefaultDuration()!=item.getDurationMinutes()
                    ||item.getInvigilators().stream().anyMatch(i->!i.isActive()))
                throw SectionDemandCompiler.bad("Ca thi chứa tài nguyên không hoạt động hoặc ngoài khung kỳ.");
            LocalDateTime start,end;
            if(historicalClock) {
                var slot=clock.get(item.getTimeSlot());
                if(slot==null||!slot.isEnabled()||slot.getStartTime()==null
                        ||!com.ess.common.util.ExamDurationPolicy.allowed(slot.getDurationMinutes())
                        ||slot.getBufferMinutes()<15||slot.getBufferMinutes()>30
                        ||item.getDurationMinutes()>slot.getDurationMinutes())
                    throw SectionDemandCompiler.bad("Snapshot ca thi không tương thích.");
                start=item.getExamDate().atTime(slot.getStartTime());
                end=start.plusMinutes(item.getDurationMinutes()).plusMinutes(slot.getBufferMinutes());
            } else {
                var slot=activeWindows.stream().filter(w->w.date().equals(item.getExamDate()) && w.slot()==item.getTimeSlot()
                        && w.minutes()>=item.getDurationMinutes()).findFirst().orElseThrow(()->SectionDemandCompiler.bad("Ca thi không còn khả dụng."));
                start=slot.begin();end=slot.end(item.getDurationMinutes());
            }
            var occupancy=SectionAwarePlanningService.occurrence(item,start,end);
            if(rules.stream().anyMatch(b->b.matches(start,end,item.getOrganizingFacultyIdSnapshot(),occupancy.room(),occupancy.teachers())))
                throw SectionDemandCompiler.bad("Ca thi giao khoảng thời gian đã khóa.");
            if(prior.stream().anyMatch(o->o.overlaps(start,end)&&(Objects.equals(o.room(),occupancy.room())
                    ||!Collections.disjoint(o.teachers(),occupancy.teachers())||!Collections.disjoint(o.students(),occupancy.students()))))
                throw SectionDemandCompiler.bad("Ca thi trùng tài nguyên hoặc sinh viên theo giờ thực tế.");
            for(var teacher:item.getInvigilators()) {
                int used=duty.merge(teacher.getId(),1,Integer::sum);
                if(teacher.getMaxDutySlots()>0&&used>teacher.getMaxDutySlots())
                    throw SectionDemandCompiler.bad("Vượt định mức tính cả lịch đang có hiệu lực.");
            }
            prior.add(occupancy);
        }
    }

    private record ActualInterval(LocalDateTime begin, LocalDateTime end) {}

    /** Exact clock shared by candidate availability and co-proposal evidence.
     * Never substitute current or default hours for an effective schedule's missing snapshot.
     */
    private ActualInterval actualInterval(ExamSession item) {
        if (item == null || item.getExamSchedule() == null || item.getExamDate() == null || item.getDurationMinutes() < 15)
            throw SectionDemandCompiler.bad("Ca thi thiếu dữ liệu thời gian.");
        var schedule = item.getExamSchedule();
        var historical = schedule.getId() != null && (SectionAwarePlanningService.effective(schedule)
                || "APPROVED".equalsIgnoreCase(schedule.getStatus()));
        LocalTime start;
        int cap, buffer;
        if (historical) {
            var slot = snapshots.findByScheduleIdOrderBySlotNumberAsc(schedule.getId()).stream()
                    .filter(x -> x.getSlotNumber() == item.getTimeSlot() && x.isEnabled()).findFirst()
                    .orElseThrow(() -> SectionDemandCompiler.bad("Lịch hiệu lực thiếu snapshot giờ thi."));
            start=slot.getStartTime();cap=slot.getDurationMinutes();buffer=slot.getBufferMinutes();
        } else {
            var config=timeframes.findTopByOrderByIdDesc()
                    .orElseThrow(() -> SectionDemandCompiler.bad("Thiếu khung giờ thực tế."));
            var slot=config.getSlots().stream().filter(x -> x.getSlotNumber() == item.getTimeSlot() && x.isEnabled())
                    .findFirst().orElseThrow(() -> SectionDemandCompiler.bad("Ca thi không còn khả dụng."));
            start=slot.getStartTime();cap=slot.getDurationMinutes();buffer=slot.getBufferMinutes();
        }
        if (start == null || buffer < 0 || cap < item.getDurationMinutes())
            throw SectionDemandCompiler.bad("Giờ thi không tương thích.");
        LocalDateTime begin=item.getExamDate().atTime(start);
        return new ActualInterval(begin,begin.plusMinutes(item.getDurationMinutes()).plusMinutes(buffer));
    }

    public boolean replacementIntervalsOverlap(ExamSession target, ExamSession other) {
        ActualInterval a=actualInterval(target),b=actualInterval(other);
        return a.begin().isBefore(b.end()) && b.begin().isBefore(a.end());
    }

    /** DRAFT co-proposal consent binds the actual clock, not only the ordinal slot. */
    public String actualClockFingerprint(ExamSession session) {
        var interval=actualInterval(session);
        return interval.begin()+"|"+interval.end();
    }

    /** Execute only after the shared lock and schedule/session locks have been acquired. */
    public void validateMove(ExamSession current, Room room, LocalDate date, int slot) {
        SectionScheduleGuard.requireSupportedPolicy(current.getExamSchedule());
        if (!SectionScheduleGuard.isSectionPolicy(current.getExamSchedule())) return;
        var projected=copy(current,room,date,slot,current.getInvigilators(),current.getDirectTeacherIdSnapshot());
        verifyCandidate(current.getExamSchedule(),replaceInSchedule(current,projected),false);
    }

    /** Must be called before editing the managed team; caller updates the returned anchor and audit atomically. */
    public Long validateReplacement(ExamSession current,List<Invigilator> prospective) {
        SectionScheduleGuard.requireSupportedPolicy(current.getExamSchedule());
        if (!SectionScheduleGuard.isSectionPolicy(current.getExamSchedule())) return current.getDirectTeacherIdSnapshot();
        var section=current.getCourseSectionId()!=null?sections.lockSnapshot(current.getCourseSectionId()):null;
        Long anchor=SectionScheduleGuard.requireTeachingTeam(current,section,prospective);
        var projected=copy(current,current.getRoom(),current.getExamDate(),current.getTimeSlot(),prospective,anchor);
        verifyCandidate(current.getExamSchedule(),replaceInSchedule(current,projected),false);
        return anchor;
    }

    private List<ExamSession> replaceInSchedule(ExamSession current,ExamSession projected) {
        if(current.getExamSchedule()==null||current.getExamSchedule().getId()==null||current.getId()==null)
            throw SectionDemandCompiler.bad("Ca thi chưa có khóa lịch.");
        var all=new ArrayList<>(sessions.findByExamScheduleId(current.getExamSchedule().getId()));
        boolean replaced=false;
        for(int i=0;i<all.size();i++) if(Objects.equals(all.get(i).getId(),current.getId())) {
            all.set(i,projected);replaced=true;break;
        }
        if(!replaced)throw SectionDemandCompiler.bad("Ca thi đã thay đổi.");
        return all;
    }

    private ExamSession copy(ExamSession original,Room room,LocalDate date,int slot,List<Invigilator> team,Long directAnchor) {
        return ExamSession.builder().id(original.getId()).examSchedule(original.getExamSchedule())
                .subject(original.getSubject()).room(room).examDate(date).timeSlot(slot)
                .durationMinutes(original.getDurationMinutes()).status(original.getStatus())
                .courseSectionId(original.getCourseSectionId()).directTeacherIdSnapshot(directAnchor)
                .responsibleDepartmentIdSnapshot(original.getResponsibleDepartmentIdSnapshot())
                .teachingRevisionSnapshot(original.getTeachingRevisionSnapshot())
                .organizingFacultyIdSnapshot(original.getOrganizingFacultyIdSnapshot())
                .registrations(new ArrayList<>(original.getRegistrations())).invigilators(new ArrayList<>(team)).build();
    }

    private ScheduleRequestDTO scopeRequest(ExamSchedule s,boolean entireTerm) {
        List<Long> ids=List.of();
        if(!entireTerm && s.getRequestedSubjectCodes()!=null&&!s.getRequestedSubjectCodes().isBlank()) {
            Set<String> codes=new HashSet<>();
            for(String raw:s.getRequestedSubjectCodes().split(",")) codes.add(SectionDemandCompiler.norm(raw));
            ids=subjects.findAll().stream().filter(x->codes.contains(SectionDemandCompiler.norm(x.getSubjectCode())))
                    .map(x->x.getId()).toList();
            if(ids.size()!=codes.size()) throw SectionDemandCompiler.bad("Phạm vi môn thi đã thay đổi.");
        }
        return ScheduleRequestDTO.builder().academicTerm(s.getAcademicTerm()).organizingFacultyId(entireTerm?null:s.getOrganizingFacultyId())
                .subjectIds(ids).startDate(s.getStartDate()).endDate(s.getEndDate())
                .mcqProctors(ExamStaffingPolicy.mcqProctorsForSchedule(s)).build();
    }
}
