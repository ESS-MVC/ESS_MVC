package com.ess.modules.solver.optimizer;

import com.ess.common.util.ExamDurationPolicy;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.*;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.service.ExamBusyTimeSnapshot;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.*;
import com.ess.modules.schedule.repository.*;
import com.ess.modules.section.CourseSectionService;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.repository.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** V2 planning adapter; no alternate publisher or direct DB writer. */
@Service
@RequiredArgsConstructor
public class SectionAwarePlanningService {
    private static final Logger LOG = LoggerFactory.getLogger(SectionAwarePlanningService.class);
    private final CourseSectionService sections;
    private final SubjectRepository subjects;
    private final StudentRepository students;
    private final StudentEnrollmentRepository enrollments;
    private final RoomRepository rooms;
    private final InvigilatorRepository invigilators;
    private final LecturerBusyTimeRepository busyTimes;
    private final ExamTimeframeConfigRepository timeframes;
    private final ExamScheduleRepository schedules;
    private final ExamSessionRepository sessions;
    private final ExamScheduleSlotSnapshotRepository slotSnapshots;
    private final ScheduleTimeBlockService blocks;
    private final HardConstraintValidator hard;
    private final TimeframePolicy timeframePolicy;
    private final SoftConstraintEvaluator soft;
    private final ConstraintConfigService weights;

    public record Candidate(ExamSchedule schedule, List<ExamSession> sessions, double softPenalty) {}

    // Read-only validation errors are returned as preflight warnings by the outer service.
    // Do not mark the outer read-only transaction rollback-only for an expected business rejection.
    @Transactional(readOnly=true, noRollbackFor=com.ess.common.exception.BusinessException.class)
    public List<SectionDemandCompiler.Demand> demand(ScheduleRequestDTO request) {
        return SectionDemandCompiler.compile(request.getAcademicTerm(),request.getOrganizingFacultyId(),
                request.getSubjectIds(),subjects.findAll(),students.findAll(),enrollments.findAll(),
                sections.listForTerm(request.getAcademicTerm()));
    }

    @Transactional(readOnly=true)
    public Optional<Candidate> plan(ScheduleRequestDTO request, int variant, Runnable budget) {
        return planInternal(request, variant, budget, false);
    }

    /** Optional quality exploration. Its private cap is caught inside this read-only transaction. */
    @Transactional(readOnly=true)
    public Optional<Candidate> planGuided(ScheduleRequestDTO request, long optionalDeadline, Runnable globalBudget) {
        Runnable optionalBudget = () -> {
            // A cancellation/interruption is a real job failure, not an optional search exhaustion.
            if (Thread.currentThread().isInterrupted()) globalBudget.run();
            if (optionalDeadline - System.nanoTime() <= 0) throw new OptionalSearchExhausted();
            globalBudget.run();
        };
        try {
            optionalBudget.run();
            var candidate = planInternal(request, 0, optionalBudget, true);
            optionalBudget.run();
            return candidate;
        } catch (OptionalSearchExhausted exhausted) {
            LOG.info("GUIDED_OPTIONAL_CAP_EXHAUSTED: optional quality search stopped; baseline fallback remains available");
            return Optional.empty();
        }
    }

    private static final class OptionalSearchExhausted extends RuntimeException {}

    private Optional<Candidate> planInternal(ScheduleRequestDTO request, int variant, Runnable budget, boolean guided) {
        int policyVersion = ExamStaffingPolicy.policyVersionForMcq(request.getMcqProctors());
        var demands=demand(request);
        for (var demand : demands) {
            var subject = demand.subject();
            if (SubjectPolicy.resolveResponsibleSolverFacultyId(subject) == null)
                throw SectionDemandCompiler.bad(SubjectPolicy.unresolvedFacultyMessage(subject));
        }
        var timeframe=timeframes.findTopByOrderByIdDesc().orElseThrow(()->SectionDemandCompiler.bad("V2 cần khung giờ thi thực tế."));
        if (request.getStartDate()==null || request.getEndDate()==null
                || !timeframePolicy.validateDateRange(request.getStartDate(),request.getEndDate(),timeframe).isEmpty())
            throw SectionDemandCompiler.bad("Khoảng thời gian không hợp lệ.");
        List<SectionCandidatePlanner.Window> windows=windows(request,timeframe);
        if (windows.isEmpty()) throw SectionDemandCompiler.bad("Không còn ca hợp lệ.");
        var allowedRooms=request.getAvailableRoomIds()==null?List.<Long>of():request.getAvailableRoomIds();
        var activeRooms=rooms.findAll().stream().filter(r->r.isActive() && (allowedRooms.isEmpty()||allowedRooms.contains(r.getId()))).toList();
        var roster=invigilators.findAll().stream().filter(i->i.isActive()).toList();
        var busy=ExamBusyTimeSnapshot.read(busyTimes);
        var activeBlocks=blocks.readActive(request.getStartDate().atStartOfDay(),request.getEndDate().plusDays(2).atStartOfDay());
        var occupied=officialOccupancy(request.getStartDate().minusDays(1),request.getEndDate().plusDays(1),null);
        var duty=new HashMap<Long,Integer>();
        occupied.forEach(o->o.teachers().forEach(id->duty.merge(id,1,Integer::sum)));
        var bySubject=demands.stream().collect(Collectors.groupingBy(d->d.subject().getId(),LinkedHashMap::new,Collectors.toList()));
        var order=new ArrayList<>(bySubject.values());
        order.sort(Comparator.comparing((List<SectionDemandCompiler.Demand> d)->d.getFirst().subject().getTargetWeek(),
                        Comparator.nullsLast(Integer::compareTo))
                .thenComparingInt(d->switch(ExamRoomPolicy.roomNeed(d.getFirst().subject())) {
                    case DRAWING,CONFLICTING -> 0; case LAB, PRACTICAL_LAB, COMPUTER_ROOM -> 1; case SPECIAL -> 2; case ANY -> 3;
                }));
        if (!order.isEmpty()) Collections.rotate(order,variant%order.size());
        var draft=ExamSchedule.builder().academicTerm(request.getAcademicTerm()).organizingFacultyId(request.getOrganizingFacultyId())
                .policyVersion(policyVersion).status("DRAFT").startDate(request.getStartDate()).endDate(request.getEndDate()).build();
        // Persist exact chosen subject scope; no inferred faculty from labels.
        draft.setRequestedSubjectCodes(order.stream().map(d->SectionDemandCompiler.norm(d.getFirst().subject().getSubjectCode()))
                .collect(Collectors.joining(",")));
        var generated=new ArrayList<ExamSession>();
        var scoringCalendar = ExamScoringCalendar.from(timeframe);
        var weeks = ExamScoringCalendar.eligibleWeeks(request.getStartDate(), request.getEndDate(), scoringCalendar.excludedDates());
        Map<String, Integer> guidedWeights = guided ? weights.getSoftWeightsMap() : Map.of();
        int dailyWeight = guidedWeights.getOrDefault("SC-06", 0);
        var classification = guided && dailyWeight > 0
                ? DailySubjectLoad.Classification.from(enrollments.findBySemesterId(request.getAcademicTerm()))
                : DailySubjectLoad.Classification.from(List.of());
        for (var subjectDemands:order) {
            budget.run();
            var subject=subjectDemands.getFirst().subject();
            var req=hard.resolveHc07Requirements(List.of(subject)).getOrDefault(subject,Hc07DepartmentPolicy.NOT_APPLICABLE);
            var candidates=new ArrayList<>(windows);
            // Prefer explicitly configured week; fall back to any valid date if needed.
            if (subject.getTargetWeek()!=null) candidates.sort(Comparator.comparing(w->
                    !Objects.equals(weeks.get(w.date()),subject.getTargetWeek())));
            if (guided) {
                var studentCodes = new HashSet<String>();
                var regularStudents = new HashSet<String>();
                var regularClasses = new HashSet<DailySubjectLoad.AdministrativeClass>();
                subjectDemands.forEach(d -> d.students().forEach(s -> {
                    studentCodes.add(SectionDemandCompiler.norm(s.getStudentCode()));
                    if (dailyWeight > 0 && classification.kind(request.getAcademicTerm(), s.getStudentCode(), subject)
                            == DailySubjectLoad.Kind.REGULAR) {
                        regularStudents.add(DailySubjectLoad.studentCode(s.getStudentCode()));
                        var group = DailySubjectLoad.administrativeClass(s.getFaculty(), s.getClassName());
                        if (group != null) regularClasses.add(group);
                    }
                }));
                candidates = new ArrayList<>(GuidedWindowRanker.order(candidates, subject, studentCodes, generated,
                        scoringCalendar, weeks, guidedWeights.getOrDefault("SC-01", 0),
                        guidedWeights.getOrDefault("SC-04", 0),
                        dailyWeight > 0 ? DailySubjectLoad.from(generated, classification) : null,
                        regularStudents, regularClasses, dailyWeight, budget));
            }
            var planner=new SectionCandidatePlanner(candidates,activeRooms,roster,activeBlocks,busy,occupied,duty,budget);
            var batch=planner.planSubject(draft,subjectDemands,req);
            if (batch.isEmpty()) return Optional.empty();
            for (ExamSession session:batch.get()) {
                generated.add(session);
                var window=windows.stream().filter(w->w.date().equals(session.getExamDate())&&w.slot()==session.getTimeSlot()).findFirst().orElseThrow();
                var occurrence=occurrence(session,window.begin(),window.end(session.getDurationMinutes()));
                occupied.add(occurrence);
                occurrence.teachers().forEach(id->duty.merge(id,1,Integer::sum));
            }
        }
        SectionScheduleGuard.requireComplete(draft,demands,generated);
        if (!hard.validateAll9HardConstraints(generated,busy,true).isEmpty()) return Optional.empty();
        budget.run();
        var scoring=soft.evaluate(generated,guided ? guidedWeights : weights.getSoftWeightsMap(),roster,scoringCalendar);
        draft.setFitnessScore(scoring.getFitnessScore()); draft.setExamSessions(generated);
        return Optional.of(new Candidate(draft,List.copyOf(generated),scoring.getTotalPenalty()));
    }

    List<SectionCandidatePlanner.Window> windows(ScheduleRequestDTO request,ExamTimeframeConfig config) {
        var available=new ArrayList<SectionCandidatePlanner.Window>();
        for (var day=request.getStartDate(); !day.isAfter(request.getEndDate());day=day.plusDays(1)) {
            if (config.getExcludedDates()!=null && config.getExcludedDates().contains(day)) continue;
            for (var slot:config.getSlots()) {
                if (!slot.isEnabled() || slot.getStartTime()==null || !ExamDurationPolicy.allowed(slot.getDurationMinutes())
                        || slot.getBufferMinutes()<15 || slot.getBufferMinutes()>30
                        || !timeframePolicy.validateSlot(day,slot.getSlotNumber(),config).isEmpty()) continue;
                available.add(new SectionCandidatePlanner.Window(day,slot.getSlotNumber(),slot.getStartTime(),slot.getDurationMinutes(),slot.getBufferMinutes()));
            }
        }
        return available;
    }

    /** Other effective official schedules use their own captured clock, never the current slot config. */
    List<SectionCandidatePlanner.Occupancy> officialOccupancy(LocalDate from,LocalDate to,Long excludeSchedule) {
        var result=new ArrayList<SectionCandidatePlanner.Occupancy>();
        for (var schedule:schedules.findAll()) {
            if (Objects.equals(schedule.getId(),excludeSchedule) || !effective(schedule)) continue;
            if (schedule.getEndDate()!=null && schedule.getEndDate().isBefore(from)
                    ||schedule.getStartDate()!=null && schedule.getStartDate().isAfter(to)) continue;
            var slots=slotSnapshots.findByScheduleIdOrderBySlotNumberAsc(schedule.getId()).stream()
                    .collect(Collectors.toMap(ExamScheduleSlotSnapshot::getSlotNumber,s->s));
            for (var session:sessions.findByExamScheduleId(schedule.getId())) {
                var date=session.getExamDate();
                if (date==null) throw SectionDemandCompiler.bad("Lịch đã công bố thiếu ngày thi.");
                if (date.isBefore(from)||date.isAfter(to)) continue;
                var slot=slots.get(session.getTimeSlot());
                if (slot==null||slot.getStartTime()==null||session.getDurationMinutes()<=0)
                    throw SectionDemandCompiler.bad("Lịch đã công bố có giao thời gian nhưng thiếu snapshot giờ thực tế.");
                var start=date.atTime(slot.getStartTime());
                result.add(occurrence(session,start,start.plusMinutes(session.getDurationMinutes()).plusMinutes(slot.getBufferMinutes())));
            }
        }
        return result;
    }

    static boolean effective(ExamSchedule schedule) {
        String status=schedule.getStatus();
        return status==null || "PUBLISHED".equalsIgnoreCase(status) || "LOCKED".equalsIgnoreCase(status)
                || "ADJUSTED".equalsIgnoreCase(status) || schedule.isLocked();
    }

    static SectionCandidatePlanner.Occupancy occurrence(ExamSession session,LocalDateTime from,LocalDateTime to) {
        Set<Long> teachers=session.getInvigilators().stream().map(i->i.getId()).collect(Collectors.toSet());
        Set<String> studentCodes=session.getRegistrations().stream().map(r->SectionDemandCompiler.norm(r.getMssv())).collect(Collectors.toSet());
        return new SectionCandidatePlanner.Occupancy(from,to,session.getRoom().getId(),teachers,studentCodes);
    }
}
