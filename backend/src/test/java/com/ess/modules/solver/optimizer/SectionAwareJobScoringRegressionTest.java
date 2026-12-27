package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class SectionAwareJobScoringRegressionTest {
    private static final LocalDate DATE = LocalDate.of(2027, 1, 4);
    private static final Map<String, Integer> SC05_ONLY =
            Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 10);

    @Test
    void oneSubjectRequestedThreeTimesStoresOnlyOneActualLayout() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var first = f.plan(DATE, 16);
        var second = f.plan(DATE, 16);
        var third = f.plan(DATE, 16);
        second.sessions().getFirst().setInvigilators(second.sessions().getFirst().getInvigilators().reversed());
        second.sessions().getFirst().setRegistrations(second.sessions().getFirst().getRegistrations().reversed());
        third.sessions().getFirst().setInvigilators(third.sessions().getFirst().getInvigilators().reversed());
        var result = f.solve(first, second, third);

        assertEquals(List.of(101L), result.getScheduleIds());
        assertEquals(List.of(first.schedule()), f.saved);
        verify(f.guard).verifyCandidate(first.schedule(), first.sessions(), false);
        verify(f.schedules, times(1)).save(any(ExamSchedule.class));
    }

    @Test
    void equalScoresDoNotCollapseGenuinelyDifferentPlacements() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var first = f.plan(DATE, 16);
        var other = f.plan(DATE.plusDays(1), 16);
        var result = f.solve(first, other);

        assertEquals(List.of(101L, 102L), result.getScheduleIds());
        assertEquals(List.of(first.schedule(), other.schedule()), f.saved);
        assertEquals(first.schedule().getFitnessScore(), other.schedule().getFitnessScore());
        assertEquals(101L, result.getScheduleId());
    }

    @Test
    void reportsAndPersistsScoreForTheFreshRoomCapacityNotTheEarlierPlan() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var plan = f.plan(DATE, 16);
        assertEquals(20, plan.sessions().getFirst().getRoom().getCapacity());
        // 16/20 is ideal at planning; 16/40 is underfilled but still valid when validated/saved.
        var freshRoom = Room.builder().id(10L).roomCode("R10").capacity(40).isActive(true).build();
        when(f.rooms.findAll()).thenReturn(List.of(freshRoom));
        var result = f.solve(plan);

        assertSame(freshRoom, f.saved.getFirst().getExamSessions().getFirst().getRoom());
        assertEquals(5.0, result.getSoftPenalties(), 0.001);
        assertEquals(99.0, result.getFitnessScore(), 0.001);
        assertEquals(99.0, f.saved.getFirst().getFitnessScore(), 0.001);
    }

    @Test
    void lowerPenaltyRanksFirstWhenTheDisplayedFitnessHasSaturatedAtZero() {
        var scoring = mock(SoftConstraintEvaluator.class);
        var f = new Fixture(scoring);
        var worse = f.plan(DATE, 16);
        var better = f.plan(DATE.plusDays(1), 16);
        when(scoring.evaluate(eq(worse.sessions()), eq(SC05_ONLY), any(), any(ExamScoringCalendar.class)))
                .thenReturn(SoftPenaltyReportDTO.builder().fitnessScore(0.0).totalPenalty(700).build());
        when(scoring.evaluate(eq(better.sessions()), eq(SC05_ONLY), any(), any(ExamScoringCalendar.class)))
                .thenReturn(SoftPenaltyReportDTO.builder().fitnessScore(0.0).totalPenalty(600).build());
        var result = f.solve(worse, better);

        assertSame(better.schedule(), f.saved.getFirst());
        assertEquals(600.0, result.getSoftPenalties(), 0.001);
    }

    @Test
    void guidedAlternativeWithLowerActualPenaltyReplacesBaselineButRespectsRequestedCount() {
        var scoring = mock(SoftConstraintEvaluator.class);
        var f = new Fixture(scoring);
        var baseline = withPenalty(f.plan(DATE, 16), 90);
        var guided = withPenalty(f.plan(DATE.plusDays(1), 16), 150);
        when(f.planning.planGuided(any(), anyLong(), any(Runnable.class))).thenReturn(Optional.of(guided));
        score(scoring, baseline, 90);
        score(scoring, guided, 10);

        var result = f.solve(baseline);

        assertEquals(List.of(101L), result.getScheduleIds());
        assertSame(guided.schedule(), f.saved.getFirst());
        assertEquals(10, result.getSoftPenalties(), 0.001);
        verify(f.planning, times(1)).planGuided(any(), anyLong(), any(Runnable.class));
        verify(f.guard).verifyCandidate(baseline.schedule(), baseline.sessions(), false);
        verify(f.guard).verifyCandidate(guided.schedule(), guided.sessions(), false);
    }

    @Test
    void optionalSearchExhaustionPreservesCompletedBaseline() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var baseline = withPenalty(f.plan(DATE, 16), 20);
        when(f.planning.planGuided(any(), anyLong(), any(Runnable.class))).thenReturn(Optional.empty());

        var result = f.solve(baseline);

        assertEquals(List.of(101L), result.getScheduleIds());
        assertSame(baseline.schedule(), f.saved.getFirst());
        verify(f.planning, times(1)).planGuided(any(), anyLong(), any(Runnable.class));
    }

    @Test
    void equalGuidedScoreKeepsCompletedBaselineWhenOnlyOneRequested() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var baseline = withPenalty(f.plan(DATE, 16), 40);
        var guided = f.plan(DATE.plusDays(1), 16);
        when(f.planning.planGuided(any(), anyLong(), any(Runnable.class))).thenReturn(Optional.of(guided));

        var result = f.solve(baseline);

        assertEquals(List.of(101L), result.getScheduleIds());
        assertSame(baseline.schedule(), f.saved.getFirst());
    }

    @Test
    void lowRemainingGlobalBudgetSkipsGuidanceAndKeepsBaseline() {
        var f = new Fixture(new SoftConstraintEvaluator());
        var baseline = withPenalty(f.plan(DATE, 16), 40);
        var result = f.solveWithin(10, baseline);

        assertEquals(List.of(101L), result.getScheduleIds());
        assertSame(baseline.schedule(), f.saved.getFirst());
        verify(f.planning, never()).planGuided(any(), anyLong(), any(Runnable.class));
    }

    private static SectionAwarePlanningService.Candidate withPenalty(SectionAwarePlanningService.Candidate candidate,
            double penalty) {
        return new SectionAwarePlanningService.Candidate(candidate.schedule(), candidate.sessions(), penalty);
    }

    private void score(SoftConstraintEvaluator evaluator, SectionAwarePlanningService.Candidate candidate, double penalty) {
        when(evaluator.evaluate(eq(candidate.sessions()), eq(SC05_ONLY), any(), any(ExamScoringCalendar.class)))
                .thenReturn(SoftPenaltyReportDTO.builder()
                        .fitnessScore(Math.max(0, 100 - penalty / 5)).totalPenalty(penalty).build());
    }

    private static final class Fixture {
        private final SectionAwarePlanningService planning = mock(SectionAwarePlanningService.class);
        private final SectionMutationGuard guard = mock(SectionMutationGuard.class);
        private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        private final RoomRepository rooms = mock(RoomRepository.class);
        private final Subject subject = Subject.builder().id(8L).subjectCode("CORE").defaultDuration(60).build();
        private final Room room = Room.builder().id(10L).roomCode("R10").capacity(20).isActive(true).build();
        private final Invigilator first = Invigilator.builder().id(11L).isActive(true).build();
        private final Invigilator second = Invigilator.builder().id(12L).isActive(true).build();
        private final List<ExamSchedule> saved = new ArrayList<>();
        private final SectionAwareJobAdapter adapter;

        Fixture(SoftConstraintEvaluator evaluator) {
            var subjectRepo = mock(SubjectRepository.class);
            var teacherRepo = mock(InvigilatorRepository.class);
            var studentRepo = mock(StudentRepository.class);
            var em = mock(EntityManager.class);
            var config = mock(ConstraintConfigService.class);
            var timeframes = mock(ExamTimeframeConfigRepository.class);
            when(em.unwrap(Session.class)).thenReturn(mock(Session.class));
            when(rooms.findAll()).thenReturn(List.of(room));
            when(subjectRepo.findAll()).thenReturn(List.of(subject));
            when(teacherRepo.findAll()).thenReturn(List.of(first, second));
            when(studentRepo.findAll()).thenReturn(IntStream.rangeClosed(1, 16)
                    .mapToObj(i -> Student.builder().studentCode("SID" + i).fullName("Sinh viên " + i).build()).toList());
            when(config.getSoftWeightsMap()).thenReturn(SC05_ONLY);
            when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                    .startDate(DATE).endDate(DATE.plusDays(5)).build()));
            when(schedules.save(any(ExamSchedule.class))).thenAnswer(invocation -> {
                ExamSchedule schedule = invocation.getArgument(0);
                saved.add(schedule);
                schedule.setId(100L + saved.size());
                return schedule;
            });
            adapter = new SectionAwareJobAdapter(planning, guard, schedules, rooms, subjectRepo,
                    teacherRepo, studentRepo, em, evaluator, config, timeframes);
            ReflectionTestUtils.setField(adapter, "enabled", true);
        }

        SectionAwarePlanningService.Candidate plan(LocalDate date, int count) {
            var schedule = ExamSchedule.builder().academicTerm("QA-SCORING").startDate(DATE)
                    .endDate(DATE.plusDays(5)).status("DRAFT").policyVersion(2).fitnessScore(100).build();
            var session = ExamSession.builder().examSchedule(schedule).subject(subject).room(room)
                    .examDate(date).timeSlot(1).durationMinutes(60).invigilators(new ArrayList<>(List.of(first, second))).build();
            IntStream.rangeClosed(1, count).forEach(i -> session.getRegistrations().add(StudentRegistration.builder()
                    .examSession(session).mssv("SID" + i).fullName("Sinh viên " + i).classGroup("QA").build()));
            return new SectionAwarePlanningService.Candidate(schedule, List.of(session), 0);
        }

        com.ess.modules.solver.validator.AlgorithmResultDTO solve(SectionAwarePlanningService.Candidate... plans) {
            return solveWithin(60, plans);
        }

        com.ess.modules.solver.validator.AlgorithmResultDTO solveWithin(long seconds, SectionAwarePlanningService.Candidate... plans) {
            var request = ScheduleRequestDTO.builder().academicTerm("QA-SCORING").solutionCount(plans.length).build();
            for (int i = 0; i < plans.length; i++) {
                when(planning.plan(eq(request), eq(i), any(Runnable.class))).thenReturn(Optional.of(plans[i]));
            }
            return adapter.solve("qa-score", request, System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds));
        }
    }
}
