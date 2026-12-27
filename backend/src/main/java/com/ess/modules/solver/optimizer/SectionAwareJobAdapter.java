package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.repository.StudentRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.TimeUnit;

/** Adapter for existing SolverJobCoordinator, not a separate job queue or publisher. */
@Component
@RequiredArgsConstructor
public class SectionAwareJobAdapter {
    private final SectionAwarePlanningService planning;
    private final SectionMutationGuard guard;
    private final ExamScheduleRepository schedules;
    private final RoomRepository rooms;
    private final SubjectRepository subjects;
    private final InvigilatorRepository teachers;
    private final StudentRepository students;
    private final EntityManager em;
    private final SoftConstraintEvaluator softEvaluator;
    private final ConstraintConfigService constraintConfigs;
    private final ExamTimeframeConfigRepository timeframes;
    @Value("${app.section-policy.enabled:false}") private boolean enabled;

    private static final long MIN_GUIDED_REMAINING = TimeUnit.SECONDS.toNanos(12);
    private static final long MAX_GUIDED_BUDGET = TimeUnit.SECONDS.toNanos(8);

    public boolean enabled() { return enabled; }

    /** The caller retains existing job lease, completion transaction and terminal fencing. */
    @Transactional(propagation=Propagation.MANDATORY)
    public AlgorithmResultDTO solve(String jobId, ScheduleRequestDTO request, long deadline) {
        if (!enabled) throw SectionDemandCompiler.bad("Chưa bật chế độ lớp học phần V2.");
        var candidates=new ArrayList<SectionAwarePlanningService.Candidate>();
        Set<Map<SessionIdentity, Long>> distinctLayouts = new HashSet<>();
        int target=request.getSolutionCount()==null?1:Math.max(1,Math.min(20,request.getSolutionCount()));
        Runnable budget=()->SolverJobCoordinator.requireJobBudget(deadline);
        for (int option=0;option<target;option++) {
            budget.run();
            planning.plan(request,option,budget).ifPresent(candidate -> {
                // Rotation can revisit the same solution even with different in-memory object/row ordering.
                if (distinctLayouts.add(layoutOf(candidate.sessions()))) candidates.add(candidate);
            });
        }
        if(candidates.isEmpty()) throw SectionDemandCompiler.bad(
                "SECTION_SEARCH_EXHAUSTED: Không tìm được phương án đầy đủ trong giới hạn tìm kiếm; không phải chứng minh vô nghiệm.");

        // Keep all completed baseline candidates. Try at most one additional candidate, leaving most
        // of the remaining deadline for the authoritative verification/score/persistence boundary.
        long guidanceStartedAt = System.nanoTime();
        long remaining = deadline - guidanceStartedAt;
        if (remaining >= MIN_GUIDED_REMAINING
                && candidates.stream().anyMatch(candidate -> candidate.softPenalty() > 0.0)) {
            long guidedDeadline = guidanceStartedAt + Math.min(MAX_GUIDED_BUDGET, remaining / 4);
            planning.planGuided(request, guidedDeadline, budget).ifPresent(candidate -> {
                if (distinctLayouts.add(layoutOf(candidate.sessions()))) candidates.add(candidate);
            });
        }

        // No commit or flush of partial plans before this boundary.
        // Explicit READ_COMMITTED and gate acquired after planning, before any draft write.
        guard.lockAfterHeuristic();
        if(em.unwrap(Session.class).isDirty())
            throw SectionDemandCompiler.bad("Không thể hoàn tất Solver V2 khi transaction đã có ghi chưa flush.");
        em.clear();
        var currentRooms=new HashMap<Long,com.ess.modules.room.entity.Room>();
        rooms.findAll().forEach(r->currentRooms.put(r.getId(),r));
        var currentSubjects=new HashMap<Long,com.ess.modules.student.entity.Subject>();
        subjects.findAll().forEach(s->currentSubjects.put(s.getId(),s));
        var currentTeachers=new HashMap<Long,Invigilator>();
        var currentStaff = teachers.findAll();
        currentStaff.forEach(t->currentTeachers.put(t.getId(),t));
        var currentStudents=new HashMap<String,com.ess.modules.student.entity.Student>();
        students.findAll().forEach(s->currentStudents.put(SectionDemandCompiler.norm(s.getStudentCode()),s));

        // Use one fresh scoring context for every alternative at the same pre-write boundary as validation.
        var scoringRoster = currentStaff.stream().filter(Invigilator::isActive).toList();
        var scoringWeights = Map.copyOf(constraintConfigs.getSoftWeightsMap());
        var scoringCalendar = ExamScoringCalendar.from(timeframes.findTopByOrderByIdDesc()
                .orElseThrow(() -> SectionDemandCompiler.bad("Thiếu khung giờ thực tế.")));
        var verified = new ArrayList<SectionAwarePlanningService.Candidate>();

        // Rebind all resources and roster details to fresh data, then verify candidate graphs before writes.
        for (var candidate:candidates) {
            budget.run();
            for (var session:candidate.sessions()) {
                var room=currentRooms.get(session.getRoom().getId());
                var subject=currentSubjects.get(session.getSubject().getId());
                if(room==null||subject==null||subject.getDefaultDuration()!=session.getDurationMinutes())
                    throw SectionDemandCompiler.bad("Môn hoặc phòng đã thay đổi khi Solver đang chạy.");
                session.setRoom(room);session.setSubject(subject);
                var staff=new ArrayList<com.ess.modules.lecturer.entity.Invigilator>();
                for(var educator:session.getInvigilators()) {
                    var now=currentTeachers.get(educator.getId());
                    if(now==null) throw SectionDemandCompiler.bad("Giám thị đã bị xóa khi Solver đang chạy.");
                    staff.add(now);
                }
                session.setInvigilators(staff);
                for(var registration:session.getRegistrations()) {
                    var now=currentStudents.get(SectionDemandCompiler.norm(registration.getMssv()));
                    if(now==null)throw SectionDemandCompiler.bad("Sinh viên đã bị xóa khi Solver đang chạy.");
                    registration.setFullName(now.getFullName()); registration.setDateOfBirth(now.getDateOfBirth());
                    registration.setClassGroup(now.getClassName()!=null?now.getClassName():"N/A");
                    registration.setFaculty(now.getFaculty()); registration.setMajor(now.getFaculty());
                }
            }
            guard.verifyCandidate(candidate.schedule(),candidate.sessions(),false);
            budget.run();
            var score = softEvaluator.evaluate(candidate.sessions(), scoringWeights, scoringRoster, scoringCalendar);
            candidate.schedule().setFitnessScore(score.getFitnessScore());
            verified.add(new SectionAwarePlanningService.Candidate(candidate.schedule(), candidate.sessions(),
                    score.getTotalPenalty()));
        }
        verified.sort(Comparator.comparingDouble((SectionAwarePlanningService.Candidate c) ->
                c.schedule().getFitnessScore()).reversed().thenComparingDouble(SectionAwarePlanningService.Candidate::softPenalty));
        var ids=new ArrayList<Long>();
        for(var candidate:verified.stream().limit(target).toList()) {
            budget.run();
            var id=SolverDraftPersistence.save(schedules,candidate.schedule(),"DRAFT",candidate.schedule().getFitnessScore(),
                    candidate.schedule().getRequestedSubjectCodes(),new ArrayList<>(candidate.sessions()));
            if(id==null)throw SectionDemandCompiler.bad("Không lưu được phương án V2.");
            ids.add(id);
        }
        var best=verified.getFirst();
        return AlgorithmResultDTO.builder().jobId(jobId).status("PROCESSING").scheduleId(ids.getFirst()).scheduleIds(List.copyOf(ids))
                .fitnessScore(best.schedule().getFitnessScore()).softPenalties(best.softPenalty()).hardViolations(0)
                .remainingConflicts(List.of()).build();
    }

    private static Map<SessionIdentity, Long> layoutOf(List<ExamSession> sessions) {
        return sessions.stream().map(session -> new SessionIdentity(session.getSubject().getId(),
                        session.getOrganizingFacultyIdSnapshot(), session.getCourseSectionId(),
                        session.getDirectTeacherIdSnapshot(), session.getExamDate(), session.getTimeSlot(),
                        session.getDurationMinutes(), session.getRoom().getId(),
                        session.getInvigilators().stream().map(Invigilator::getId).sorted().toList(),
                        session.getRegistrations().stream().map(reg -> SectionDemandCompiler.norm(reg.getMssv()))
                                .sorted().toList()))
                .collect(Collectors.groupingBy(identity -> identity, Collectors.counting()));
    }

    private record SessionIdentity(Long subjectId, Long facultyId, Long sectionId, Long directTeacherId,
            LocalDate date, int slot, int duration, Long roomId, List<Long> teachers, List<String> students) {}
}
