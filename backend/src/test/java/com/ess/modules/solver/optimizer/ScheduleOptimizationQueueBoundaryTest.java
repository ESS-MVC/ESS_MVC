package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.dto.SolverProgressEvent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.SolverProgressServiceImpl;
import com.ess.modules.schedule.service.SolverRestoreCacheInvalidator;
import com.ess.modules.solver.entity.SolverJob;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleOptimizationQueueBoundaryTest {
    private static final LocalDate DATE = LocalDate.of(2027, 1, 4);
    private static final String TERM = "TERM-QA";
    private static final String TIMEOUT = "QA preflight query exceeded its budget";

    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
    private final RoomRepository rooms = mock(RoomRepository.class);
    private final SubjectRepository subjects = mock(SubjectRepository.class);
    private final InvigilatorRepository invigilators = mock(InvigilatorRepository.class);
    private final BottleneckAnalysisService preflight = mock(BottleneckAnalysisService.class);
    private final SolverJobStore store = mock(SolverJobStore.class);
    private final SolverJobRepository jobs = mock(SolverJobRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final LocalSolverRestoreGate restoreGate = new LocalSolverRestoreGate();
    private final ScheduleOptimizationService service = spy(new ScheduleOptimizationService(schedules, sessions, rooms,
            subjects, invigilators, new HardConstraintValidator(), mock(SubjectClusteringService.class), preflight));

    @Test void wiredDisabledCampusAdapterNeverQueuesLegacyNewSchedule() {
        var adapter=mock(SectionAwareJobAdapter.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"sectionAdapter",adapter);
        assertEquals(409,assertThrows(BusinessException.class,() -> service.queueAutoScheduling(request().build())).getCode());
        verifyNoInteractions(store,schedules);
    }

    private void durableQueue(boolean admitted) {
        service.setLocalSolverRestoreGate(restoreGate);
        service.setSolverJobRepository(jobs);
        service.setSolverJobStore(store);
        service.setTransactionTemplate(new TransactionTemplate(manager));
        service.setEventPublisher(events);
        when(manager.getTransaction(any())).thenAnswer(ignored -> new SimpleTransactionStatus());
        when(store.reserve(eq(TERM), anyString())).thenReturn(admitted);
    }

    private ScheduleRequestDTO.ScheduleRequestDTOBuilder request() {
        return ScheduleRequestDTO.builder().academicTerm(" "+TERM+" ").startDate(DATE).endDate(DATE)
                .populationSize(1).maxGenerations(1).solutionCount(1);
    }

    private SolverJob persisted(String id,String status,Long scheduleId) {
        return SolverJob.builder().jobId(id).academicTerm(TERM).status(status).scheduleId(scheduleId)
                .progressPercent(100).build();
    }

    private String await(ScheduleRequestDTO request) throws Exception {
        String id = service.queueAutoScheduling(request);
        service.getJobFuture(id).get(5, TimeUnit.SECONDS);
        return id;
    }

    @Test
    void requiresTransactionManagerBeforeCreatingDurableAdmission() {
        service.setSolverJobStore(store);
        assertThrows(IllegalStateException.class, () -> service.queueAutoScheduling(request().build()));
        verifyNoInteractions(preflight, store, schedules);
    }

    @Test
    void normalizedDurableConflictIs409AndNeverStartsPreflight() {
        durableQueue(false);
        var conflict = assertThrows(BusinessException.class, () -> service.queueAutoScheduling(request().build()));
        assertEquals(409, conflict.getCode());
        verify(store).reserve(eq(TERM), anyString());
        verifyNoInteractions(manager, preflight, schedules, events);
    }

    @Test
    void rejectsUnknownSubjectBeforeAdmissionEvenWhenOtherCandidateExists() {
        durableQueue(true);
        when(subjects.findAll()).thenReturn(List.of(course()));
        var failure = assertThrows(BusinessException.class,
                () -> service.queueAutoScheduling(request().subjectIds(List.of(21L, 100L)).build()));
        assertEquals(400, failure.getCode());
        assertTrue(failure.getMessage().contains("100"));
        verifyNoInteractions(store, preflight, schedules);
    }

    @Test
    void existingButInactiveRoomCannotBeSubmittedAndDoesNotConsumeLease() {
        durableQueue(true);
        when(subjects.findAll()).thenReturn(List.of(course()));
        when(rooms.findAll()).thenReturn(List.of(room(),Room.builder().id(98L).isActive(false).build()));
        var failure = assertThrows(BusinessException.class, () -> service.queueAutoScheduling(
                request().subjectIds(List.of(21L)).availableRoomIds(List.of(4L,98L)).build()));
        assertEquals(400, failure.getCode());
        assertTrue(failure.getMessage().contains("98"));
        verifyNoInteractions(store, preflight, schedules);
    }

    @Test
    void preflightTimeoutRollsBackReadSideStoresFailedJobAndNeverWritesDraft() throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenThrow(new QueryTimeoutException(TIMEOUT));
        when(store.fail(anyString(), anyLong(), eq(TIMEOUT))).thenReturn(true);
        String id = await(request().build());
        when(jobs.findByJobId(id)).thenReturn(Optional.of(persisted(id,"FAILED",null)));
        assertEquals("FAILED", service.getJobStatus(id).getStatus());
        verify(store).fail(eq(id), anyLong(), eq(TIMEOUT));
        verify(store).expireJob(id);
        verify(manager).getTransaction(argThat(TransactionDefinition::isReadOnly));
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
        verify(events).publishEvent((Object) argThat((SolverProgressEvent ev) ->
                id.equals(ev.getJobId()) && "FAILED".equals(ev.getStatus())));
        verifyNoInteractions(schedules);
    }

    @Test
    void rejectedFailureCasDoesNotEmitFalseFailureOrOverridePersistedWinner() throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenThrow(new QueryTimeoutException(TIMEOUT));
        when(store.fail(anyString(), anyLong(), eq(TIMEOUT))).thenReturn(false);
        String id = await(request().build());
        when(jobs.findByJobId(id)).thenReturn(Optional.of(persisted(id,"COMPLETED",201L)));
        var result = service.getJobStatus(id);
        assertEquals("COMPLETED", result.getStatus());
        assertEquals(201L, result.getScheduleId());
        verify(store).fail(eq(id), anyLong(), eq(TIMEOUT));
        verify(events, never()).publishEvent((Object) argThat((SolverProgressEvent ev) -> "FAILED".equals(ev.getStatus())));
        verifyNoInteractions(schedules);
    }

    @Test
    void storageFailureWhileRecordingFailedJobLeavesDurableStatusAuthoritative() throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenThrow(new QueryTimeoutException(TIMEOUT));
        when(store.fail(anyString(), anyLong(), eq(TIMEOUT))).thenThrow(new IllegalStateException("QA store transient failure"));
        String id = await(request().build());
        when(jobs.findByJobId(id)).thenReturn(Optional.of(persisted(id,"PROCESSING",null)));
        assertEquals("PROCESSING", service.getJobStatus(id).getStatus());
        verify(store).expireJob(id);
        verify(events, never()).publishEvent((Object) argThat((SolverProgressEvent ev) -> "FAILED".equals(ev.getStatus())));
        verifyNoInteractions(schedules);
    }

    @Test
    void infeasiblePreflightPersistsTerminalInWriteTransactionNoScheduleAndKeepsDetailForSameDurableRow() throws Exception {
        durableQueue(true);
        var problem = BottleneckItemDTO.builder().severity("ERROR").message("QA missing usable room").build();
        when(preflight.analyzeBottlenecks(any())).thenReturn(List.of(problem));
        when(preflight.hasInfeasibleBottlenecks(List.of(problem))).thenReturn(true);
        String id = await(request().build());
        verify(store).complete(eq(id), eq("INFEASIBLE"), argThat(v ->
                v.getScheduleId()==null && v.getHardViolations()==1 && v.getBottlenecks().equals(List.of(problem))),
                anyLong(), eq(problem.getMessage()));
        verify(manager).getTransaction(argThat(TransactionDefinition::isReadOnly));
        verify(manager).getTransaction(argThat(v -> !v.isReadOnly()));
        verify(manager, times(2)).commit(any());
        verifyNoInteractions(schedules);
        when(jobs.findByJobId(id)).thenReturn(Optional.of(persisted(id,"INFEASIBLE",null)));
        assertEquals(List.of(problem), service.getJobStatus(id).getBottlenecks());
    }

    @Test
    void scopedSolverDraftOnlyRegistersEligibleDeduplicatedEnrollmentInRequestedTermAndSubject() throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenReturn(List.of());
        when(subjects.findAll()).thenReturn(List.of(course(),Subject.builder().id(31L).subjectCode("OTHER").build()));
        when(rooms.findAll()).thenReturn(List.of(room()));
        when(invigilators.findAll()).thenReturn(List.of(staff(1),staff(2)));
        when(schedules.save(any())).thenAnswer(invocation -> {
            ExamSchedule s = invocation.getArgument(0);
            s.setId(301L);
            return s;
        });
        var enrollment = mock(StudentEnrollmentRepository.class);
        var roster = mock(StudentRepository.class);
        service.setStudentEnrollmentRepository(enrollment);
        service.setStudentRepository(roster);
        when(roster.findAll()).thenReturn(List.of(Student.builder().studentCode("STA").fullName("Synthetic A").build()));
        when(enrollment.findAll()).thenReturn(List.of(
                en("STA"," course ", "term-qa", true), en("STA","COURSE",TERM,true), en("STB","COURSE",TERM,true),
                en("OTHER-TERM","COURSE","OTHER",true), en("INELIGIBLE","COURSE",TERM,false),
                en("OTHER-COURSE","OTHER",TERM,true), en(null,"COURSE",TERM,true)));
        var id = await(request().subjectIds(List.of(21L)).availableRoomIds(List.of(4L)).build());
        var captor = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(schedules).save(captor.capture());
        ExamSchedule draft = captor.getValue();
        assertEquals("DRAFT", draft.getStatus());
        assertEquals(1, draft.getExamSessions().size());
        List<StudentRegistration> students = draft.getExamSessions().getFirst().getRegistrations();
        assertEquals(2, students.size());
        assertEquals(Set.of("STA","STB"), students.stream().map(StudentRegistration::getMssv).collect(Collectors.toSet()));
        assertEquals(Set.of("COURSE"), service.getRequestedSubjectCodes(301L));
        verify(store).complete(eq(id), eq("COMPLETED"), argThat(v -> Long.valueOf(301L).equals(v.getScheduleId())),
                anyLong(), isNull());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 1, 0})
    void durableSolverRequiresEveryExplicitSubjectAtAllocation(int remaining) throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenReturn(List.of());
        var second = Subject.builder().id(22L).subjectCode("SECOND").subjectName("Synthetic second course").faculty("CNTT")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").expectedStudents(2).defaultDuration(90).build();
        var both = List.of(course(), second);
        when(subjects.findAll()).thenReturn(both, both.subList(0, remaining));
        when(rooms.findAll()).thenReturn(List.of(room()));
        when(invigilators.findAll()).thenReturn(List.of(staff(1), staff(2)));
        when(schedules.save(any())).thenAnswer(invocation -> {
            ExamSchedule draft = invocation.getArgument(0);
            draft.setId(301L);
            return draft;
        });

        var id = await(request().subjectIds(List.of(21L, 22L)).build());
        if (remaining == 2) {
            var captured = ArgumentCaptor.forClass(ExamSchedule.class);
            verify(schedules).save(captured.capture());
            var draft = captured.getValue();
            assertEquals("DRAFT", draft.getStatus());
            assertEquals(Set.of("COURSE", "SECOND"),
                    Set.of(draft.getRequestedSubjectCodes().split(",")));
            assertEquals(Set.of(21L, 22L), draft.getExamSessions().stream()
                    .map(s -> s.getSubject().getId()).collect(Collectors.toSet()));
            verify(store).complete(eq(id), eq("COMPLETED"), argThat(v ->
                            Long.valueOf(301L).equals(v.getScheduleId()) && v.getHardViolations() == 0),
                    anyLong(), isNull());
        } else {
            String diagnostic = "Không tìm thấy môn học với ID: " + (remaining == 0 ? "[21, 22]" : "[22]");
            verify(store).complete(eq(id), eq("INFEASIBLE"), argThat(v ->
                            v.getScheduleId() == null && v.getHardViolations() == 2 - remaining
                                    && v.getRemainingConflicts().size() == 1
                                    && "MISSING_REQUESTED_SUBJECTS".equals(v.getRemainingConflicts().getFirst().getConflictType())),
                    anyLong(), eq(diagnostic));
            verifyNoInteractions(schedules);
            verify(events, never()).publishEvent((Object) argThat((SolverProgressEvent e) ->
                    e.getJobId().equals(id) && "COMPLETED".equals(e.getStatus())));
        }
    }

    @Test
    void realAllocationPartialCannotCompleteOrLeaveAPublishableDraft() throws Exception {
        durableQueue(true);
        // Both subjects survive admission. This witness targets actual room/slot contention,
        // not an early bottleneck response or a missing catalog entry.
        when(preflight.analyzeBottlenecks(any())).thenReturn(List.of());
        var second = Subject.builder().id(22L).subjectCode("SECOND").subjectName("Synthetic second course").faculty("CNTT")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").expectedStudents(2).defaultDuration(90).build();
        when(subjects.findAll()).thenReturn(List.of(course(), second));
        when(rooms.findAll()).thenReturn(List.of(room()));
        when(invigilators.findAll()).thenReturn(List.of(staff(1), staff(2)));
        var timeframes = mock(ExamTimeframeConfigRepository.class);
        service.setExamTimeframeConfigRepository(timeframes);
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(DATE).endDate(DATE)
                .slots(List.of(ExamSlotConfig.builder().slotNumber(1).startTime(LocalTime.of(8, 0))
                        .durationMinutes(90).enabled(true).build())).build()));
        when(schedules.save(any())).thenAnswer(invocation -> {
            ExamSchedule diagnostic = invocation.getArgument(0);
            diagnostic.setId(302L);
            return diagnostic;
        });

        var id = await(request().subjectIds(List.of(21L, 22L)).availableRoomIds(List.of(4L)).build());

        var capture = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(schedules, times(1)).save(capture.capture());
        var diagnostic = capture.getValue();
        assertEquals("INFEASIBLE", diagnostic.getStatus(), "A partial placement is a diagnostic, not a draft");
        assertEquals(1, diagnostic.getExamSessions().size(), "Prove this fixture placed exactly one of the two subjects");
        assertEquals(1, diagnostic.getExamSessions().getFirst().getTimeSlot());
        assertEquals(Set.of("COURSE", "SECOND"), Set.of(diagnostic.getRequestedSubjectCodes().split(",")));
        verify(store).complete(eq(id), eq("INFEASIBLE"), argThat(
                        result -> Long.valueOf(302L).equals(result.getScheduleId()) && result.getHardViolations() == 1),
                anyLong(), argThat(msg -> msg != null && !msg.isBlank()));
        verify(events, never()).publishEvent((Object) argThat((SolverProgressEvent event) ->
                id.equals(event.getJobId()) && "COMPLETED".equals(event.getStatus())));
    }

    @Test
    void restoreDropsLocalProgressResultAndLegacyScopeForReusedIds() throws Exception {
        durableQueue(true);
        when(preflight.analyzeBottlenecks(any())).thenReturn(List.of());
        when(subjects.findAll()).thenReturn(List.of(course()));
        when(rooms.findAll()).thenReturn(List.of(room()));
        when(invigilators.findAll()).thenReturn(List.of(staff(1), staff(2)));
        when(schedules.save(any())).thenAnswer(invocation -> {
            ExamSchedule draft = invocation.getArgument(0);
            draft.setId(301L);
            return draft;
        });
        String id = await(request().subjectIds(List.of(21L)).build());
        var restoredSameIds = persisted(id, "COMPLETED", 301L);
        restoredSameIds.setFitnessScore(17.0);
        restoredSameIds.setExecutionTimeMillis(63_000L);
        when(jobs.findByJobId(id)).thenReturn(Optional.of(restoredSameIds));
        var progress = new SolverProgressServiceImpl(service);
        progress.publishProgress(SolverProgressEvent.builder().jobId(id).percent(100)
                .status("COMPLETED").currentStep("Old process snapshot").build());
        assertEquals(Set.of("COURSE"), service.getRequestedSubjectCodes(301L));
        assertNotEquals(17.0, service.getJobStatus(id).getFitnessScore());
        assertEquals("Old process snapshot", progress.getProgressSnapshot(id).getCurrentStep());

        new SolverRestoreCacheInvalidator(service, progress).evictAfterImport();

        // Restored legacy schedule 301 has no persisted scope; it must not borrow the old one.
        assertTrue(service.getRequestedSubjectCodes(301L).isEmpty());
        assertEquals(17.0, service.getJobStatus(id).getFitnessScore());
        assertEquals(63L, progress.getProgressSnapshot(id).getElapsedSeconds());
        assertNotEquals("Old process snapshot", progress.getProgressSnapshot(id).getCurrentStep());
    }

    @Test
    void restoreFirstRejectsAdmissionBeforeCatalogAndDurableWrites() throws Exception {
        durableQueue(true);
        try (var ignored = restoreGate.acquireRestore()) {
            assertEquals(409, assertThrows(BusinessException.class, () -> service.queueAutoScheduling(
                    request().subjectIds(List.of(21L)).build())).getCode());
            verifyNoInteractions(subjects, rooms, store, preflight, schedules, events);
        }
        var id = await(request().build());
        verify(store).reserve(TERM, id);
        try (var ignored = restoreGate.acquireRestore()) {
            // Ordinary terminal completion releases the same local gate.
        }
    }

    @Test
    void queuedCancellationClosesAdmissionLeaseAndNeverRunsSolverAfterRestoreStarts() throws Exception {
        durableQueue(true);
        var pending = new CompletableFuture<Void>();
        var queued = new AtomicReference<Runnable>();
        doAnswer(call -> {
            queued.set(call.getArgument(0));
            return pending;
        }).when(service).dispatchSolverWork(any());
        when(store.reserve(eq(TERM), anyString())).thenAnswer(call -> {
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
            return true; // The local lease is already held while durable admission executes.
        });
        when(store.fail(anyString(), anyLong(), anyString())).thenReturn(true);
        String id = service.queueAutoScheduling(request().build());
        assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
        assertTrue(pending.cancel(false));
        verify(store).fail(eq(id), anyLong(), contains("bị hủy"));
        try (var ignored = restoreGate.acquireRestore()) {
            queued.get().run(); // Simulate a stale executor delivery: cancellation owns cleanup.
            verifyNoInteractions(preflight, schedules);
            verify(events, never()).publishEvent((Object) argThat((SolverProgressEvent e) -> "COMPLETED".equals(e.getStatus())));
            assertTrue(service.getRequestedSubjectCodes(301L).isEmpty());
        }
    }

    @Test
    void cancellingRunningFutureDoesNotReleaseLeaseUntilWorkerActuallyStops() throws Exception {
        durableQueue(true);
        var started = new CountDownLatch(1);
        var proceed = new CountDownLatch(1);
        var physicallyFinished = new CountDownLatch(1);
        when(preflight.analyzeBottlenecks(any())).thenAnswer(call -> {
            started.countDown();
            if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("synthetic worker release timeout");
            return List.of();
        });
        doAnswer(call -> {
            Runnable work = call.getArgument(0);
            return CompletableFuture.runAsync(() -> {
                try { work.run(); } finally { physicallyFinished.countDown(); }
            });
        }).when(service).dispatchSolverWork(any());

        try {
            String id = service.queueAutoScheduling(request().build());
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertTrue(service.getJobFuture(id).cancel(false));
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
        } finally {
            proceed.countDown();
        }
        assertTrue(physicallyFinished.await(5, TimeUnit.SECONDS));
        try (var ignored = restoreGate.acquireRestore()) {
            // Only actual termination, not cancellation of the future, made this possible.
        }
    }

    @Test
    void rejectedDispatchAndPreflightExceptionsReleaseLocalGate() throws Exception {
        durableQueue(true);
        when(store.fail(anyString(), anyLong(), anyString())).thenReturn(true);
        doThrow(new RejectedExecutionException("synthetic executor rejection"))
                .doCallRealMethod().when(service).dispatchSolverWork(any());
        assertThrows(RejectedExecutionException.class, () -> service.queueAutoScheduling(request().build()));
        verify(store).fail(anyString(), anyLong(), eq("synthetic executor rejection"));
        try (var ignored = restoreGate.acquireRestore()) {
            // No submitted worker owns the failed dispatch.
        }

        when(preflight.analyzeBottlenecks(any())).thenThrow(new IllegalStateException("synthetic preflight failure"));
        String id = await(request().build());
        verify(store).fail(eq(id), anyLong(), eq("synthetic preflight failure"));
        try (var ignored = restoreGate.acquireRestore()) {
            // Ordinary worker exceptions release in the runnable, not in the caller.
        }
    }

    @Test
    void restoreIsNotAdmittedUntilEveryLocalJobLeaseIsClosedExactlyOnce() {
        var first = restoreGate.acquireJob();
        var second = restoreGate.acquireJob();
        try {
            first.close();
            first.close();
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
        } finally {
            first.close();
            second.close();
        }
        try (var ignored = restoreGate.acquireRestore()) {
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireJob).getCode());
        }
    }

    @Test
    void synchronousSolverKeepsGateUntilItsWriteTransactionCompletes() {
        service.setLocalSolverRestoreGate(restoreGate);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var result = service.runHeuristicSolver("SYN-DIRECT", request().build());
            assertEquals("INFEASIBLE", result.getStatus());
            assertEquals(409, assertThrows(BusinessException.class, restoreGate::acquireRestore).getCode());
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            try (var ignored = restoreGate.acquireRestore()) {
                // Completion, including rollback, releases the internal direct call.
            }
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    private Subject course() {
        return Subject.builder().id(21L).subjectCode("COURSE").subjectName("Synthetic course").faculty("CNTT").isGeneral(true)
                .examFormat("MULTIPLE_CHOICE").specialRoomRequirement("NONE").expectedStudents(2).defaultDuration(90).build();
    }

    private Room room() {
        return Room.builder().id(4L).roomCode("R04").capacity(20).roomType("STANDARD").isActive(true).build();
    }

    private Invigilator staff(long id) {
        return Invigilator.builder().id(id).teacherCode("QA"+id).facultyId(1L).departmentId(1L)
                .maxDutySlots(8).isActive(true).build();
    }

    private StudentEnrollment en(String student, String subject, String term, boolean eligible) {
        return StudentEnrollment.builder().studentCode(student).subjectCode(subject).semesterId(term)
                .courseClassCode("SYNTH-CLASS").isEligible(eligible).build();
    }
}
