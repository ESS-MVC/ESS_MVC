package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CurrentSoftPenaltyReportServiceTest {
    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    private final ExamScheduleRepository saved = mock(ExamScheduleRepository.class);
    private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
    private final ConstraintConfigService configs = mock(ConstraintConfigService.class);
    private final InvigilatorRepository roster = mock(InvigilatorRepository.class);
    private final ExamTimeframeConfigRepository calendar = mock(ExamTimeframeConfigRepository.class);
    private final SoftConstraintEvaluator evaluator = new SoftConstraintEvaluator();
    private final CurrentSoftPenaltyReportService service =
            new CurrentSoftPenaltyReportService(saved, sessions, configs, calendar, roster, evaluator);

    @Test
    void rereadsWeightAndPreservesSavedScoreAndOldEvaluatorSemantics() {
        var schedule = fixture(42L, 72.556);
        when(configs.getSoftWeightsMap()).thenReturn(weights(2), weights(9));
        var first = service.report(List.of(42L)).reports().getFirst();
        var second = service.report(List.of(42L)).reports().getFirst();
        assertEquals(new BigDecimal("72.556"), first.savedFitnessScore());
        assertEquals(first.savedFitnessScore(), second.savedFitnessScore());
        assertEquals(2.0, first.criteria().getFirst().penalty().doubleValue());
        assertEquals(9.0, second.criteria().getFirst().penalty().doubleValue());
        assertEquals(7.0, second.currentTotalPenalty().subtract(first.currentTotalPenalty()).doubleValue());
        assertEquals(first.criteria().subList(1, 6), second.criteria().subList(1, 6));
        var legacy = evaluator.evaluate(schedule, weights(9), teachers(), ExamScoringCalendar.from(frame()));
        assertEquals(legacy.getTotalPenalty(), second.currentTotalPenalty().doubleValue());
        assertEquals(legacy.getFitnessScore(), second.currentFitnessScore().doubleValue());
        assertEquals(List.of(1L, 2L), second.criteria().getFirst().examples().getFirst().sessions()
                .stream().map(s -> s.id()).toList());
        assertFalse(second.toString().contains("SYN-STUDENT-PRIVATE"));
        assertEquals(second.currentTotalPenalty().doubleValue(), second.criteria().stream().map(r -> r.penalty())
                .reduce(BigDecimal.ZERO, BigDecimal::add).add(second.displayRoundingAdjustment()).doubleValue());
        verify(saved, never()).save(any());
        verify(sessions, never()).save(any());
    }

    @Test
    void returnsFiveCriteriaWithCaseExamplesAndLoadsSharedInputsOnceForTwoSchedules() throws Exception {
        fixture(42L, 72.556);
        fixture(43L, 83.35);
        when(configs.getSoftWeightsMap()).thenReturn(weights(6));
        var result = service.report(List.of(43L, 42L));
        assertEquals("CURRENT_CONFIG", result.basis());
        assertEquals(List.of(43L,42L), result.reports().stream().map(s -> s.scheduleId()).toList());
        for (var report : result.reports()) {
            assertEquals("CURRENT_DATE_RANGE", report.calendarBasis());
            // Keep the original positive assertions on the first five; absent classification is neutral for SC-06.
            assertEquals(6, report.criteria().size());
            assertTrue(report.criteria().subList(0, 5).stream().allMatch(c -> c.caseCount() > 0 && c.penalty().signum() > 0
                    && !c.examples().getFirst().sessions().isEmpty()));
            assertEquals("SC-06", report.criteria().get(5).code());
            assertEquals(0, report.criteria().get(5).caseCount());
            assertEquals(0, report.criteria().get(5).penalty().signum());
            assertEquals(3, report.sc06UnknownRegistrations());
        }
        verify(configs, times(1)).getSoftWeightsMap();
        verify(roster, times(1)).findAll();
        verify(calendar, times(1)).findTopByOrderByIdDesc();
        var tx = CurrentSoftPenaltyReportService.class.getMethod("report", List.class).getAnnotation(Transactional.class);
        assertTrue(tx.readOnly());
        assertEquals(Isolation.REPEATABLE_READ, tx.isolation());
    }

    @Test
    void keepsCaseCountWhenExamplesAreBounded() {
        var list = fixture(42L, 72.556);
        var expanded = java.util.stream.LongStream.rangeClosed(1, 22).mapToObj(i -> ExamSession.builder().id(i)
                .examDate(MONDAY).timeSlot(1).durationMinutes(60).subject(list.getFirst().getSubject())
                .room(list.getFirst().getRoom()).registrations(List.of(StudentRegistration.builder().mssv("SYN-" + i).build()))
                .build()).toList();
        when(sessions.findByExamScheduleId(42L)).thenReturn(expanded);
        when(configs.getSoftWeightsMap()).thenReturn(weights(3));
        var result = service.report(List.of(42L)).reports().getFirst().criteria().get(4);
        assertEquals(22,result.caseCount());
        assertEquals(20,result.examples().size());
    }

    @Test
    void explicitlyLabelsFallbackAndRejectsBadSelectionOrMissingSchedule() {
        fixture(42L, 72.556);
        when(configs.getSoftWeightsMap()).thenReturn(weights(3));
        when(calendar.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        assertEquals("ORDINAL_FALLBACK", service.report(List.of(42L)).reports().getFirst().calendarBasis());
        assertThrows(BusinessException.class, () -> service.report(List.of(42L,42L)));
        assertThrows(ResourceNotFoundException.class, () -> service.report(List.of(57L)));
    }

    @Test
    void anUnmappedSessionDoesNotRemoveClocksFromPairsWithCurrentTimesOnReload() {
        var input = new java.util.ArrayList<>(fixture(42L, 72.556));
        input.get(1).setTimeSlot(3);
        input.get(2).setExamDate(MONDAY.plusDays(8)); // This unrelated date is outside the current clock.
        input.get(2).setRegistrations(List.of(StudentRegistration.builder().mssv("SYN-OTHER").build()));
        var configured = frame();
        configured.setSlots(List.of(
                ExamSlotConfig.builder().slotNumber(1).startTime(LocalTime.of(8, 0)).durationMinutes(60).enabled(true).build(),
                ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(9, 0)).durationMinutes(45).enabled(false).build(),
                ExamSlotConfig.builder().slotNumber(3).startTime(LocalTime.of(10, 0)).durationMinutes(60).enabled(true).build()));
        when(calendar.findTopByOrderByIdDesc()).thenReturn(Optional.of(configured));
        when(sessions.findByExamScheduleId(42L)).thenReturn(input);
        when(configs.getSoftWeightsMap()).thenReturn(weights(6));

        var compareScore = evaluator.evaluate(input, weights(6), teachers(), ExamScoringCalendar.from(configured));
        assertEquals(6.0, compareScore.getBreakdownByConstraint().get("SC-01"));
        for (int reload = 0; reload < 2; reload++) {
            var detailed = service.report(List.of(42L)).reports().getFirst();
            assertEquals(compareScore.getTotalPenalty(), detailed.currentTotalPenalty().doubleValue());
            assertEquals(compareScore.getFitnessScore(), detailed.currentFitnessScore().doubleValue());
            assertEquals(6.0, detailed.criteria().getFirst().penalty().doubleValue());
            assertEquals("CURRENT_WITH_ORDINAL_FALLBACK", detailed.calendarBasis());
            assertEquals(new BigDecimal("72.556"), detailed.savedFitnessScore());
        }
    }

    @Test
    void reportIncludesActualSc06PenaltyAndReportsMissingClassWithoutDisclosingStudent() {
        fixture(42L, 72.556);
        when(configs.getSoftWeightsMap()).thenReturn(weights(6));
        var enrollmentRepository = mock(StudentEnrollmentRepository.class);
        evaluator.setEnrollmentRepository(enrollmentRepository);
        when(enrollmentRepository.findBySemesterId("SYN-TERM")).thenReturn(
                java.util.stream.IntStream.rangeClosed(1,3).mapToObj(i -> StudentEnrollment.builder()
                        .semesterId("SYN-TERM").studentCode("SYN-STUDENT-PRIVATE").subjectCode("SYN-MON-"+i)
                        .enrollmentType(EnrollmentType.REGULAR).isEligible(true).build()).toList());

        var report = service.report(List.of(42L)).reports().getFirst();
        var rule = report.criteria().get(5);

        assertEquals("SC-06", rule.code());
        assertEquals(5, rule.weight());
        assertEquals(5.0, rule.penalty().doubleValue());
        assertEquals(1, rule.caseCount());
        assertEquals(0, report.sc06UnknownRegistrations());
        assertEquals(3, report.sc06MissingClassRegistrations());
        assertFalse(report.toString().contains("SYN-STUDENT-PRIVATE"));
        assertEquals(new BigDecimal("72.556"), report.savedFitnessScore());
    }

    private List<ExamSession> fixture(long id,double fitness) {
        var schedule = ExamSchedule.builder().id(id).academicTerm("SYN-TERM").fitnessScore(fitness)
                .startDate(MONDAY).endDate(MONDAY.plusDays(5)).build();
        var room = Room.builder().id(11L).roomCode("SYN-ROOM").roomType("STANDARD").capacity(4).build();
        var student = StudentRegistration.builder().mssv("SYN-STUDENT-PRIVATE").build();
        var assigned = List.of(teachers().getFirst());
        var list = java.util.stream.IntStream.rangeClosed(1,3).mapToObj(i -> ExamSession.builder().id((long) i)
                .examDate(i == 3 ? MONDAY.plusDays(2) : MONDAY).timeSlot(i == 2 ? 2 : 1).durationMinutes(60)
                .examSchedule(schedule).room(room).subject(Subject.builder().id((long) i).subjectCode("SYN-MON-"+i).isGeneral(false).build())
                .registrations(List.of(student)).invigilators(assigned).build()).toList();
        when(saved.findById(id)).thenReturn(Optional.of(schedule));
        when(sessions.findByExamScheduleId(id)).thenReturn(list);
        when(calendar.findTopByOrderByIdDesc()).thenReturn(Optional.of(frame()));
        when(roster.findAll()).thenReturn(teachers());
        return list;
    }
    private List<Invigilator> teachers() {
        return List.of(Invigilator.builder().id(1L).fullName("SYN T1").facultyId(1L).departmentId(1L).build(),
                Invigilator.builder().id(2L).fullName("SYN T2").facultyId(1L).departmentId(1L).build());
    }
    private Map<String,Integer> weights(int sc01) {
        return Map.of("SC-01",sc01,"SC-02",8,"SC-03",6,"SC-04",7,"SC-05",5,"SC-06",5);
    }
    private ExamTimeframeConfig frame() {
        return ExamTimeframeConfig.builder().startDate(MONDAY).endDate(MONDAY.plusDays(6)).slots(List.of(
                ExamSlotConfig.builder().slotNumber(1).startTime(LocalTime.of(8,0)).durationMinutes(60).enabled(true).build(),
                ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(9,30)).durationMinutes(60).enabled(true).build()
        )).build();
    }
}

