package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.ScheduleComparisonDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO.DisplayMetric;
import com.ess.modules.schedule.dto.SelectOfficialResultDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import com.ess.modules.solver.optimizer.SectionMutationGuard;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ScheduleComparisonServiceImplTest {
    @org.junit.jupiter.api.BeforeEach
    void declareOfficialSelectionIsolationForUnproxiedUnitTests() {
        org.springframework.transaction.support.TransactionSynchronizationManager
                .setCurrentTransactionIsolationLevel(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
    }

    @org.junit.jupiter.api.AfterEach
    void clearDeclaredIsolation() {
        org.springframework.transaction.support.TransactionSynchronizationManager
                .setCurrentTransactionIsolationLevel(null);
    }


    @Mock
    private ExamScheduleRepository examScheduleRepository;
    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private LifecycleSuccessAuditWriter auditWriter;

    private ScheduleComparisonService service;

    @BeforeEach
    void setUp() {
        service = new ScheduleComparisonServiceImpl(examScheduleRepository, examSessionRepository, auditWriter);
    }

    @Test
    void currentWeightedPenaltyUsesTheSameCalendarAndEligibleRosterAsSolver() {
        LocalDate day = LocalDate.of(2027, 1, 4);
        var existing = ExamSchedule.builder().id(1L).academicTerm("SYNTHETIC")
                .status("DRAFT").fitnessScore(91.24).build();
        var other = ExamSchedule.builder().id(2L).academicTerm("SYNTHETIC")
                .status("DRAFT").fitnessScore(88.0).build();
        var active = Invigilator.builder().id(31L).facultyId(9L).departmentId(2L).isActive(true).build();
        var unassigned = Invigilator.builder().id(32L).facultyId(9L).departmentId(2L).isActive(true).build();
        var inactive = Invigilator.builder().id(33L).facultyId(9L).departmentId(2L).isActive(false).build();
        var student = StudentRegistration.builder().mssv("SYNTHETIC-1").build();
        var sessions = List.of(
                ExamSession.builder().id(11L).examSchedule(existing).examDate(day)
                        .timeSlot(1).durationMinutes(60).registrations(List.of(student))
                        .invigilators(List.of(active)).build(),
                ExamSession.builder().id(12L).examSchedule(existing).examDate(day)
                        .timeSlot(3).durationMinutes(60).registrations(List.of(student))
                        .invigilators(List.of(active)).build());
        var timeframe = ExamTimeframeConfig.builder().startDate(day).endDate(day.plusDays(2))
                .slots(List.of(slot(1, 7, true), slot(2, 9, false), slot(3, 13, true))).build();
        var weights = Map.of("SC-01", 10, "SC-02", 8, "SC-03", 0, "SC-04", 0, "SC-05", 0);
        var evaluator = new SoftConstraintEvaluator();
        var activeRepo = mock(InvigilatorRepository.class);
        var timeframeRepo = mock(ExamTimeframeConfigRepository.class);
        var config = mock(ConstraintConfigService.class);
        var impl = (ScheduleComparisonServiceImpl) service;
        impl.setSoftConstraintEvaluator(evaluator);
        impl.setConstraintConfigService(config);
        impl.setSoftScoringContextSources(activeRepo, timeframeRepo);
        when(activeRepo.findAll()).thenReturn(List.of(active, unassigned, inactive));
        when(timeframeRepo.findTopByOrderByIdDesc()).thenReturn(Optional.of(timeframe));
        when(config.getSoftWeightsMap()).thenReturn(weights);
        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(other));
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(sessions);

        var solverReport = evaluator.evaluate(sessions, weights, List.of(active, unassigned),
                ExamScoringCalendar.from(timeframe));
        var result = service.compareSchedules(List.of(1L, 2L));
        var item = result.getItems().getFirst();

        assertEquals(18.0, solverReport.getTotalPenalty());
        assertEquals(Math.round(solverReport.getTotalPenalty()), item.getSoftViolationCount());
        assertEquals(91.2, item.getFitnessScore());
        assertEquals(2, item.getTotalSessions());
        assertEquals(1, item.getTotalExamDays());
        assertEquals(1L, result.getRecommendedScheduleId());
        verify(activeRepo).findAll();
        verify(timeframeRepo).findTopByOrderByIdDesc();
        verify(config).getSoftWeightsMap();
        verify(examScheduleRepository, never()).saveAll(any());
    }

    private ExamSlotConfig slot(int number, int hour, boolean enabled) {
        return ExamSlotConfig.builder().slotNumber(number).startTime(LocalTime.of(hour, 0))
                .durationMinutes(60).enabled(enabled).build();
    }

    @Test
    void compareSchedules_rejectsFewerThanTwoOrMoreThanThreeIds() {
        assertThrows(BusinessException.class, () -> service.compareSchedules(List.of(1L)));
        assertThrows(BusinessException.class, () -> service.compareSchedules(List.of(1L, 2L, 3L, 4L)));
    }

    @Test
    void compareSchedules_computesMetricsAndHighlightsBestSolutionForThreeSchedules() {
        ExamSchedule s1 = ExamSchedule.builder().id(1L).academicTerm("HK1 2026-2027").status("DRAFT").fitnessScore(88.0).build();
        ExamSchedule s2 = ExamSchedule.builder().id(2L).academicTerm("HK1 2026-2027").status("DRAFT").fitnessScore(95.5).build();
        ExamSchedule s3 = ExamSchedule.builder().id(3L).academicTerm("HK1 2026-2027").status("DRAFT").fitnessScore(91.0).build();

        Room room40 = Room.builder().id(10L).roomCode("A101").capacity(40).build();
        Invigilator gv1 = Invigilator.builder().id(200L).teacherCode("GV01").fullName("Nguyễn A").build();
        Invigilator gv2 = Invigilator.builder().id(201L).teacherCode("GV02").fullName("Trần B").build();

        ExamSession s1Slot1 = ExamSession.builder()
                .id(11L).examSchedule(s1).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1).room(room40)
                .invigilators(List.of(gv1))
                .registrations(List.of(StudentRegistration.builder().mssv("SV001").fullName("SV 1").build()))
                .build();
        ExamSession s1Slot2 = ExamSession.builder()
                .id(12L).examSchedule(s1).examDate(LocalDate.of(2026, 12, 16)).timeSlot(2).room(room40)
                .invigilators(List.of(gv1))
                .registrations(List.of(StudentRegistration.builder().mssv("SV001").fullName("SV 1").build()))
                .build();

        ExamSession s2Slot1 = ExamSession.builder()
                .id(21L).examSchedule(s2).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1).room(room40)
                .invigilators(List.of(gv1, gv2))
                .registrations(List.of(StudentRegistration.builder().mssv("SV001").fullName("SV 1").build()))
                .build();

        ExamSession s3Slot1 = ExamSession.builder()
                .id(31L).examSchedule(s3).examDate(LocalDate.of(2026, 12, 16)).timeSlot(1).room(room40)
                .invigilators(List.of(gv1))
                .registrations(List.of())
                .build();

        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(s1));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(s2));
        when(examScheduleRepository.findById(3L)).thenReturn(Optional.of(s3));
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(s1Slot1, s1Slot2));
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of(s2Slot1));
        when(examSessionRepository.findByExamScheduleId(3L)).thenReturn(List.of(s3Slot1));

        ScheduleComparisonDTO result = service.compareSchedules(List.of(1L, 2L, 3L));

        assertEquals(3, result.getItems().size());
        assertEquals(2L, result.getRecommendedScheduleId());
        assertEquals(2L, result.getBestFitnessScheduleId());
        assertEquals(1, result.getItems().get(0).getStudentConsecutiveExams());
        assertEquals(0, result.getItems().get(1).getStudentConsecutiveExams());
        assertEquals(1, result.getItems().get(1).getTotalExamDays());
        assertFalse(result.getItems().get(1).getUnavailableDisplayMetrics().contains(DisplayMetric.CONSECUTIVE_EXAMS));
        assertTrue(result.getItems().get(2).getUnavailableDisplayMetrics().contains(DisplayMetric.CONSECUTIVE_EXAMS));
        assertFalse(result.getItems().get(2).getUnavailableDisplayMetrics().contains(DisplayMetric.INVIGILATOR_DEVIATION));
    }

    @Test
    void selectOfficialSchedule_locksInPublicationOrderAndArchivesOnlyCurrentEligibleSiblings() {
        String term = "SYNTHETIC 2027";
        var selected = publicationState(2L, term, "DRAFT");
        var archivedPeer = publicationState(1L, term, "ARCHIVED");
        var eligible = publicationState(3L, term, "DRAFT");
        var normalizedPeer = publicationState(4L, " synthetic 2027 ", "DRAFT");
        var unrelatedNewPeer = publicationState(5L, " synthetic 20270 ", "PUBLISHED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace())
                .thenReturn(List.of(eligible, normalizedPeer, selected, archivedPeer),
                        List.of(eligible, normalizedPeer, selected, archivedPeer, unrelatedNewPeer));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(1L, 2L, 3L));
        when(examScheduleRepository.lockPublicationState(1L)).thenReturn(Optional.of(archivedPeer));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(selected));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(eligible));
        when(examScheduleRepository.lockPublicationState(4L)).thenReturn(Optional.of(normalizedPeer));
        when(examScheduleRepository.archiveByOfficialSelection(3L)).thenReturn(1);

        SelectOfficialResultDTO result = service.selectOfficialSchedule(2L);

        assertEquals(2L, result.getOfficialScheduleId());
        assertTrue(result.isOfficial());
        assertEquals(List.of(3L), result.getArchivedScheduleIds());
        assertEquals("DRAFT", result.getStatus());
        var calls = inOrder(examScheduleRepository);
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        calls.verify(examScheduleRepository).lockPublicationState(1L);
        calls.verify(examScheduleRepository).lockPublicationState(2L);
        calls.verify(examScheduleRepository).lockPublicationState(3L);
        calls.verify(examScheduleRepository).lockPublicationState(4L);
        calls.verify(examScheduleRepository).findOfficialSelectionTermIds(2L);
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        calls.verify(examScheduleRepository).archiveByOfficialSelection(3L);
        verify(examScheduleRepository, never()).lockPublicationState(5L);
        verify(examScheduleRepository, never()).archiveByOfficialSelection(1L);
        verify(examScheduleRepository, never()).archiveByOfficialSelection(4L);
        verify(examScheduleRepository, never()).findById(anyLong());
        verify(examScheduleRepository, never()).saveAll(any());
        verify(auditWriter).recordDiff("SELECT_OFFICIAL_SCHEDULE", "ExamSchedule#2", null,
                Map.of("officialScheduleId", 2L, "academicTerm", term, "status", "DRAFT",
                        "archivedScheduleIds", List.of(3L)));
        verifyNoMoreInteractions(auditWriter);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true,false})
    void campusSelectionRejectsLegacyDraftBeforeArchivingOrAuditing(boolean enabled) {
        String term = "QA CAMPUS";
        var legacy = publicationState(2L, term, "DRAFT");
        var sibling = publicationState(3L, term, "DRAFT");
        var guard = mock(SectionMutationGuard.class);
        when(guard.enabled()).thenReturn(enabled);
        ReflectionTestUtils.setField(service, "sectionMutation", guard);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(legacy, sibling));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L, 3L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(legacy));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(sibling));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(ExamSchedule.builder()
                .id(2L).academicTerm(term).status("DRAFT").policyVersion(1).build()));

        var ex = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(2L));

        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("cần sinh lại"), ex.getMessage());
        var calls = inOrder(guard, examScheduleRepository);
        if (enabled) calls.verify(guard).lockBeforeReads();
        else verify(guard,never()).lockBeforeReads();
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(examSessionRepository, auditWriter);
    }

    @Test
    void campusSelectionKeepsAlreadyPublishedLegacyScheduleReadableAndIdempotent() {
        String term = "QA CAMPUS";
        var published = publicationState(2L, term, "PUBLISHED");
        var guard = mock(SectionMutationGuard.class);
        when(guard.enabled()).thenReturn(true);
        ReflectionTestUtils.setField(service, "sectionMutation", guard);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(published));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(published));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(ExamSchedule.builder()
                .id(2L).academicTerm(term).status("PUBLISHED").policyVersion(1).build()));

        var result = service.selectOfficialSchedule(2L);

        assertEquals(2L, result.getOfficialScheduleId());
        assertEquals("PUBLISHED", result.getStatus());
        assertEquals(List.of(), result.getArchivedScheduleIds());
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(examSessionRepository, auditWriter);
    }

    @Test
    void selectOfficialSchedule_rejectsAnAlternativeWhenNormalizedTermAlreadyPublished() {
        var selected = publicationState(2L, "SYNTHETIC 2027", "DRAFT");
        var approved = publicationState(3L, "SYNTHETIC 2027", "APPROVED");
        var published = publicationState(1L, " synthetic 2027 ", "PUBLISHED");
        var cache = mock(com.ess.modules.student.service.StudentScheduleCache.class);
        ((ScheduleComparisonServiceImpl) service).setStudentScheduleCache(cache);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(approved, selected, published));
        // Legacy SQL equality may not include the leading-space sibling, but publication normalizes it.
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L, 3L));
        when(examScheduleRepository.lockPublicationState(1L)).thenReturn(Optional.of(published));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(selected));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(approved));
        lenient().when(examScheduleRepository.archiveByOfficialSelection(3L)).thenReturn(1);

        var error = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(2L));

        assertEquals(409, error.getCode());
        assertTrue(error.getMessage().contains("#1"), error.getMessage());
        var calls = inOrder(examScheduleRepository);
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        calls.verify(examScheduleRepository).lockPublicationState(1L);
        calls.verify(examScheduleRepository).lockPublicationState(2L);
        calls.verify(examScheduleRepository).lockPublicationState(3L);
        calls.verify(examScheduleRepository).findOfficialSelectionTermIds(2L);
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verify(examScheduleRepository, never()).save(any());
        verify(examScheduleRepository, never()).saveAll(any());
        verifyNoInteractions(cache, auditWriter);
    }

    @Test
    void selectOfficialSchedule_keepsSelectingTheAlreadyPublishedScheduleLegal() {
        var published = publicationState(2L, "SYNTHETIC 2027", "PUBLISHED");
        var draft = publicationState(3L, "SYNTHETIC 2027", "DRAFT");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(draft, published));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L, 3L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(published));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(draft));
        when(examScheduleRepository.archiveByOfficialSelection(3L)).thenReturn(1);

        var result = service.selectOfficialSchedule(2L);

        assertEquals(2L, result.getOfficialScheduleId());
        assertEquals("PUBLISHED", result.getStatus());
        assertTrue(result.isOfficial());
        assertEquals(List.of(3L), result.getArchivedScheduleIds());
        verify(examScheduleRepository, never()).archiveByOfficialSelection(2L);
        verify(examScheduleRepository).archiveByOfficialSelection(3L);
    }

    @Test
    void selectingAnAlreadyOfficialScheduleWithoutArchivingDoesNotAudit() {
        var published = publicationState(2L, "SYNTHETIC 2027", "PUBLISHED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(published));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(published));

        var result = service.selectOfficialSchedule(2L);

        assertTrue(result.isOfficial());
        assertEquals(List.of(), result.getArchivedScheduleIds());
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void selectOfficialSchedule_rejectsNewUnlockedSiblingRatherThanArchivingIt() {
        var selected = publicationState(2L, "SYNTHETIC", "APPROVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(selected));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L), List.of(2L, 3L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(selected));

        assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(2L));

        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verify(examScheduleRepository, never()).lockPublicationState(3L);
    }

    @Test
    void selectOfficialSchedule_rejectsNewUnlockedNormalizedSiblingAbsentFromSqlArchivalIds() {
        var selected = publicationState(2L, "SYNTHETIC 2027", "DRAFT");
        var eligible = publicationState(3L, "SYNTHETIC 2027", "APPROVED");
        var newlyPublished = publicationState(1L, " synthetic 2027 ", "PUBLISHED");
        var cache = mock(com.ess.modules.student.service.StudentScheduleCache.class);
        ((ScheduleComparisonServiceImpl) service).setStudentScheduleCache(cache);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace())
                .thenReturn(List.of(eligible, selected), List.of(eligible, selected, newlyPublished));
        // The archival query still excludes the alias in both reads.
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L, 3L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(selected));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(eligible));
        lenient().when(examScheduleRepository.archiveByOfficialSelection(3L)).thenReturn(1);

        var error = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(2L));

        assertEquals(409, error.getCode());
        var calls = inOrder(examScheduleRepository);
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        calls.verify(examScheduleRepository).findOfficialSelectionTermIds(2L);
        calls.verify(examScheduleRepository).lockPublicationState(2L);
        calls.verify(examScheduleRepository).lockPublicationState(3L);
        calls.verify(examScheduleRepository).findOfficialSelectionTermIds(2L);
        calls.verify(examScheduleRepository).lockOfficialSelectionTermKeyspace();
        verify(examScheduleRepository, never()).lockPublicationState(1L);
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verify(examScheduleRepository, never()).save(any());
        verify(examScheduleRepository, never()).saveAll(any());
        verifyNoInteractions(cache, auditWriter);
    }

    private ExamScheduleRepository.PublicationState publicationState(long id, String term, String status) {
        return new ExamScheduleRepository.PublicationState() {
            public Long getId() { return id; }
            public String getAcademicTerm() { return term; }
            public String getStatus() { return status; }
            public Number getLockedFlag() { return "PUBLISHED".equals(status) || "LOCKED".equals(status) ? 1 : 0; }
        };
    }

    @Test
    void compareSchedules_marksSoleNonArchivedScheduleAsOfficial() {
        ExamSchedule official = ExamSchedule.builder().id(2L).academicTerm("HK1 2026-2027").status("DRAFT").fitnessScore(95.0).build();
        ExamSchedule archived = ExamSchedule.builder().id(1L).academicTerm("HK1 2026-2027").status("ARCHIVED").fitnessScore(88.0).build();

        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(official));
        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(archived));
        when(examScheduleRepository.findAllByAcademicTerm("HK1 2026-2027")).thenReturn(List.of(archived, official));
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of());
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of());

        ScheduleComparisonDTO result = service.compareSchedules(List.of(2L, 1L));

        assertTrue(result.getItems().get(0).isOfficial());
        assertFalse(result.getItems().get(1).isOfficial());
    }

    @Test
    void compareSchedules_doesNotCountDiagnosticDraftAgainstOfficialSelection() {
        ExamSchedule official = ExamSchedule.builder().id(2L).academicTerm("HK1_2027")
                .status("DRAFT").fitnessScore(95.0).build();
        ExamSchedule diagnostic = ExamSchedule.builder().id(3L).academicTerm("HK1_2027")
                .status("INFEASIBLE").fitnessScore(11.0).build();
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(official));
        when(examScheduleRepository.findById(3L)).thenReturn(Optional.of(diagnostic));
        when(examScheduleRepository.findAllByAcademicTerm("HK1_2027")).thenReturn(List.of(official, diagnostic));
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of());
        when(examSessionRepository.findByExamScheduleId(3L)).thenReturn(List.of());

        ScheduleComparisonDTO comparison = service.compareSchedules(List.of(2L, 3L));

        assertTrue(comparison.getItems().get(0).isOfficial());
        assertFalse(comparison.getItems().get(1).isOfficial());
        assertEquals("INFEASIBLE", diagnostic.getStatus());
    }

    @Test
    void compareSchedules_marksPublishedOfficialEvenWhenHigherFitnessDraftRecommended() {
        ExamSchedule published = ExamSchedule.builder().id(1L).academicTerm("HK1 2026-2027")
                .status("PUBLISHED").fitnessScore(80.0).build();
        ExamSchedule draft = ExamSchedule.builder().id(2L).academicTerm("HK1 2026-2027")
                .status("DRAFT").fitnessScore(95.0).build();

        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(published));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(draft));
        when(examScheduleRepository.findAllByAcademicTerm("HK1 2026-2027"))
                .thenReturn(List.of(published, draft));
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of());
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of());

        ScheduleComparisonDTO result = service.compareSchedules(List.of(1L, 2L));

        assertEquals(2L, result.getRecommendedScheduleId());
        assertTrue(result.getItems().get(0).isOfficial());
        assertFalse(result.getItems().get(1).isOfficial());
    }

    @Test
    void compareSchedules_usesSoftConstraintEvaluatorPenalty() {
        ExamSchedule schedule = ExamSchedule.builder().id(1L).academicTerm("HK1 2026-2027")
                .status("DRAFT").fitnessScore(90.0).build();
        ExamSchedule other = ExamSchedule.builder().id(2L).academicTerm("HK1 2026-2027")
                .status("DRAFT").fitnessScore(80.0).build();
        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(schedule));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(other));
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of());
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of());

        SoftConstraintEvaluator evaluator = mock(SoftConstraintEvaluator.class);
        ConstraintConfigService configService = mock(ConstraintConfigService.class);
        ScheduleComparisonServiceImpl impl = (ScheduleComparisonServiceImpl) service;
        impl.setSoftConstraintEvaluator(evaluator);
        impl.setConstraintConfigService(configService);
        when(configService.getSoftWeightsMap()).thenReturn(Map.of());
        when(evaluator.evaluate(anyList(), anyMap()))
                .thenReturn(SoftPenaltyReportDTO.builder().totalPenalty(42.0).build());

        ScheduleComparisonDTO result = service.compareSchedules(List.of(1L, 2L));

        assertEquals(42, result.getItems().get(0).getSoftViolationCount());
        verify(evaluator, times(2)).evaluate(anyList(), anyMap());
    }

    @Test
    void selectOfficialSchedule_throwsNotFoundWhenScheduleMissing() {
        when(examScheduleRepository.lockPublicationState(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.selectOfficialSchedule(99L));
    }

    @Test
    void selectOfficialSchedule_rejectsArchivedSchedule() {
        var archived = publicationState(5L, "SYNTHETIC", "ARCHIVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(archived));
        when(examScheduleRepository.lockPublicationState(5L)).thenReturn(Optional.of(archived));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.selectOfficialSchedule(5L)).getCode());
    }

    @Test
    void selectOfficialSchedule_rejectsInfeasibleScheduleWithoutArchivingOrAuditing() {
        var selected = publicationState(5L, "SYNTHETIC", "INFEASIBLE");
        var alternative = publicationState(6L, "SYNTHETIC", "APPROVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(selected, alternative));
        when(examScheduleRepository.findOfficialSelectionTermIds(5L)).thenReturn(List.of(5L, 6L));
        when(examScheduleRepository.lockPublicationState(5L)).thenReturn(Optional.of(selected));
        when(examScheduleRepository.lockPublicationState(6L)).thenReturn(Optional.of(alternative));
        var cache = mock(com.ess.modules.student.service.StudentScheduleCache.class);
        ((ScheduleComparisonServiceImpl) service).setStudentScheduleCache(cache);

        var error = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(5L));

        assertEquals(409, error.getCode());
        assertTrue(error.getMessage().contains("INFEASIBLE"));
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(auditWriter, cache);
    }

    @Test
    void compareSchedules_keepsInfeasibleOptionVisibleWithoutCallingItOfficial() {
        var infeasible = ExamSchedule.builder().id(5L).academicTerm("SYNTHETIC").status("INFEASIBLE").build();
        var archived = ExamSchedule.builder().id(6L).academicTerm("SYNTHETIC").status("ARCHIVED").build();
        when(examScheduleRepository.findById(5L)).thenReturn(Optional.of(infeasible));
        when(examScheduleRepository.findById(6L)).thenReturn(Optional.of(archived));
        lenient().when(examScheduleRepository.findAllByAcademicTerm("SYNTHETIC"))
                .thenReturn(List.of(infeasible, archived));

        var result = service.compareSchedules(List.of(5L, 6L));

        assertEquals(2, result.getItems().size());
        var diagnostic = result.getItems().getFirst();
        assertEquals(5L, diagnostic.getScheduleId());
        assertEquals("INFEASIBLE", diagnostic.getStatus());
        assertFalse(diagnostic.isOfficial());
        assertNull(result.getRecommendedScheduleId());
    }

    @Test
    void compareSchedules_doesNotRecommendHigherScoringDiagnosticOrArchivedOptions() {
        String term = "QA-COMPARE";
        var diagnostic = ExamSchedule.builder().id(1L).academicTerm(term)
                .status("INFEASIBLE").fitnessScore(85).build();
        var history = ExamSchedule.builder().id(2L).academicTerm(term)
                .status("ARCHIVED").fitnessScore(95).build();
        var valid = ExamSchedule.builder().id(3L).academicTerm(term)
                .status("DRAFT").fitnessScore(70).build();
        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(diagnostic));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(history));
        when(examScheduleRepository.findById(3L)).thenReturn(Optional.of(valid));

        var result = service.compareSchedules(List.of(1L, 2L, 3L));

        assertEquals(List.of(1L, 2L, 3L), result.getItems().stream().map(i -> i.getScheduleId()).toList());
        assertEquals(2L, result.getBestFitnessScheduleId(), "Retain the descriptive best saved fitness");
        assertEquals(3L, result.getRecommendedScheduleId(), "Recommend only an eligible alternative");
    }

    @Test
    void selectOfficialSchedule_refusesAmbientIsolationWithoutGapLocksBeforeAccessingTheRepository() {
        var levels = java.util.Arrays.asList(null, java.sql.Connection.TRANSACTION_READ_COMMITTED);
        for (Integer level : levels) {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .setCurrentTransactionIsolationLevel(level);
            assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,
                    () -> service.selectOfficialSchedule(5L));
        }
        verifyNoInteractions(examScheduleRepository, auditWriter);
    }

    @Test
    void selectOfficialPreservesApprovedPeer() {
        String term = "HK1 2026-2027";
        var chosen = publicationState(30L, term, "DRAFT");
        var approvedPeer = publicationState(32L, term, "APPROVED");
        var otherDraft = publicationState(31L, term, "DRAFT");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace())
                .thenReturn(List.of(chosen, otherDraft, approvedPeer));
        when(examScheduleRepository.lockPublicationState(30L)).thenReturn(Optional.of(chosen));
        when(examScheduleRepository.lockPublicationState(31L)).thenReturn(Optional.of(otherDraft));
        when(examScheduleRepository.lockPublicationState(32L)).thenReturn(Optional.of(approvedPeer));
        when(examScheduleRepository.findOfficialSelectionTermIds(30L)).thenReturn(List.of(30L, 31L, 32L));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(30L));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("APPROVED"));
        verify(examScheduleRepository, never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(auditWriter);

        // An ordinary DRAFT sibling is still eligible for archival.
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(chosen, otherDraft));
        when(examScheduleRepository.findOfficialSelectionTermIds(30L)).thenReturn(List.of(30L, 31L));
        when(examScheduleRepository.archiveByOfficialSelection(31L)).thenReturn(1);
        assertEquals(List.of(31L), service.selectOfficialSchedule(30L).getArchivedScheduleIds());
        verify(examScheduleRepository).archiveByOfficialSelection(31L);
    }

    @Test
    void compareSchedulesUsesEachSavedPolicyWithoutChangingRanking() {
        // Same term; mode comes from persisted ExamSchedule, not from currently chosen mode or staffing count.
        var old = ExamSchedule.builder().id(1L).academicTerm("SYNTHETIC").status("DRAFT").fitnessScore(90).policyVersion(2).build();
        var two = ExamSchedule.builder().id(2L).academicTerm("SYNTHETIC").status("DRAFT").fitnessScore(95).policyVersion(3).build();
        var unknown = ExamSchedule.builder().id(3L).academicTerm("SYNTHETIC").status("DRAFT").fitnessScore(80).policyVersion(4).build();
        when(examScheduleRepository.findById(1L)).thenReturn(Optional.of(old));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(two));
        when(examScheduleRepository.findById(3L)).thenReturn(Optional.of(unknown));
        var result = service.compareSchedules(List.of(1L,2L,3L));
        assertEquals(2,result.getItems().get(0).getPolicyVersion());
        assertEquals(1,result.getItems().get(0).getMcqProctors());
        assertEquals(3,result.getItems().get(1).getPolicyVersion());
        assertEquals(2,result.getItems().get(1).getMcqProctors());
        assertEquals(4,result.getItems().get(2).getPolicyVersion());
        assertNull(result.getItems().get(2).getMcqProctors());
        assertEquals(2L,result.getRecommendedScheduleId());
        assertEquals(2L,result.getBestFitnessScheduleId());
        verify(examScheduleRepository,never()).saveAll(any());
    }


    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {2,3})
    void campusSelectionRejectsUnknownDraftBeforeArchivingAnySibling(int unsupportedId) {
        String term = "QA CAMPUS";
        var selected = publicationState(2L,term,"DRAFT");
        var sibling = publicationState(3L,term,"DRAFT");
        var guard = mock(SectionMutationGuard.class);
        when(guard.enabled()).thenReturn(true);
        ReflectionTestUtils.setField(service,"sectionMutation",guard);
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(selected,sibling));
        when(examScheduleRepository.findOfficialSelectionTermIds(2L)).thenReturn(List.of(2L,3L));
        when(examScheduleRepository.lockPublicationState(2L)).thenReturn(Optional.of(selected));
        when(examScheduleRepository.lockPublicationState(3L)).thenReturn(Optional.of(sibling));
        when(examScheduleRepository.findById(2L)).thenReturn(Optional.of(ExamSchedule.builder()
                .id(2L).academicTerm(term).status("DRAFT").policyVersion(unsupportedId==2?4:3).build()));
        if (unsupportedId==3) when(examScheduleRepository.findById(3L)).thenReturn(Optional.of(ExamSchedule.builder()
                .id(3L).academicTerm(term).status("DRAFT").policyVersion(4).build()));
        var ex = assertThrows(BusinessException.class, () -> service.selectOfficialSchedule(2L));
        assertEquals(409,ex.getCode());
        assertTrue(ex.getMessage().contains("chưa được hỗ trợ"));
        verify(examScheduleRepository,never()).archiveByOfficialSelection(anyLong());
        verifyNoInteractions(examSessionRepository,auditWriter);
    }
}
