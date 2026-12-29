package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SolverStaffingAdmissionTest {
    private static final LocalDate START = LocalDate.of(2027, 2, 1);
    private static final LocalDate END = START.plusDays(3);

    @Test
    void queuedRequestKeepsPinnedStaffingAndDetachedScopeAfterCallerMutation() {
        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(31L).isActive(true).build()));
        when(subjects.findAll()).thenReturn(List.of(Subject.builder().id(21L).build()));
        // The compatibility constructor contains no DB/transaction infrastructure.
        var coordinator = new SolverJobCoordinator(rooms, subjects);
        var subjectIds = new ArrayList<>(List.of(21L));
        var roomIds = new ArrayList<>(List.of(31L));
        var request = baseRequest().subjectIds(subjectIds).availableRoomIds(roomIds).organizingFacultyId(1L)
                .populationSize(40).maxGenerations(25).solutionCount(3).mcqProctors(2).build();
        var deferred = new AtomicReference<Runnable>();
        var observed = new AtomicReference<ScheduleRequestDTO>();
        var future = new CompletableFuture<Void>();
        String jobId = coordinator.queueAutoScheduling(request, work -> {
            assertTrue(deferred.compareAndSet(null, work));
            return future;
        }, (id, selected, deadline) -> {
            observed.set(selected);
            return AlgorithmResultDTO.builder().status("INFEASIBLE").hardViolations(1)
                    .remainingConflicts(List.of()).build();
        }, null, true);
        try {
            assertTrue(coordinator.isTermLocked("QA-MCQ"));
            assertNotNull(deferred.get());
            assertNull(observed.get());
            // Modify both the DTO fields and the original list instances after acceptance.
            subjectIds.add(22L);
            roomIds.clear();
            request.setAcademicTerm("OTHER");
            request.setStartDate(START.plusDays(7));
            request.setEndDate(END.plusDays(7));
            request.setOrganizingFacultyId(2L);
            request.setPopulationSize(99);
            request.setMaxGenerations(98);
            request.setSolutionCount(1);
            request.setMcqProctors(1);
            request.setSubjectIds(List.of(99L));
            request.setAvailableRoomIds(List.of(98L));
            deferred.get().run();
            future.complete(null);

            var actual = observed.get();
            assertNotNull(actual);
            assertNotSame(request, actual);
            assertEquals("QA-MCQ", actual.getAcademicTerm());
            assertEquals(START, actual.getStartDate());
            assertEquals(END, actual.getEndDate());
            assertEquals(1L, actual.getOrganizingFacultyId());
            assertEquals(40, actual.getPopulationSize());
            assertEquals(25, actual.getMaxGenerations());
            assertEquals(3, actual.getSolutionCount());
            assertEquals(2, actual.getMcqProctors());
            assertEquals(List.of(21L), actual.getSubjectIds());
            assertEquals(List.of(31L), actual.getAvailableRoomIds());
            assertThrows(UnsupportedOperationException.class, () -> actual.getSubjectIds().add(22L));
            assertThrows(UnsupportedOperationException.class, () -> actual.getAvailableRoomIds().clear());
            assertEquals("INFEASIBLE", coordinator.getJobStatus(jobId).getStatus());
            assertFalse(coordinator.isTermLocked("QA-MCQ"));
        } finally {
            if (!future.isDone()) future.cancel(false);
        }
    }

    @Test
    void snapshotRetainsNullDefaultAndNullCatalogEntriesForPreciseValidation() {
        var req = baseRequest().subjectIds(new ArrayList<>(Arrays.asList(21L, null))).build();
        var copy = SolverJobCoordinator.snapshotRequest(req);
        req.getSubjectIds().clear();
        req.setMcqProctors(2);
        req.setAvailableRoomIds(List.of(77L));
        assertNull(copy.getMcqProctors());
        assertNull(copy.getAvailableRoomIds());
        assertEquals(Arrays.asList(21L, null), copy.getSubjectIds());
        assertThrows(UnsupportedOperationException.class, () -> copy.getSubjectIds().clear());
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsInvalidOrUnsupportedModeBeforeGateCatalogReservationOrDispatch() {
        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        var jobs = mock(SolverJobRepository.class);
        var store = mock(SolverJobStore.class);
        var gate = mock(LocalSolverRestoreGate.class);
        var dispatcher = (Function<Runnable, CompletableFuture<Void>>) mock(Function.class);
        var solver = mock(SolverJobCoordinator.BoundedSolver.class);
        var coordinator = new SolverJobCoordinator(rooms, subjects);
        coordinator.setLocalSolverRestoreGate(gate);
        coordinator.setSolverJobRepository(jobs);
        coordinator.setSolverJobStore(store);

        var disabled = assertThrows(BusinessException.class, () -> coordinator.queueAutoScheduling(
                baseRequest().mcqProctors(2).build(), dispatcher, solver, null, false));
        assertEquals(409, disabled.getCode());
        for (int invalid : List.of(-1, 0, 3)) {
            for (boolean campus : List.of(false, true)) {
                var error = assertThrows(BusinessException.class, () -> coordinator.queueAutoScheduling(
                        baseRequest().mcqProctors(invalid).build(), dispatcher, solver, null, campus));
                assertEquals(400, error.getCode());
            }
        }
        verifyNoInteractions(rooms, subjects, jobs, store, gate, dispatcher, solver);
    }

    @Test
    void campusWriteWhitelistAllowsV2V3PreservesLegacyAndFailsClosedOnUnknownVersions() {
        var v1 = ExamSchedule.builder().policyVersion(1).build();
        assertFalse(SectionScheduleGuard.isSectionPolicy(v1));
        assertDoesNotThrow(() -> SectionScheduleGuard.requireSupportedPolicy(v1));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> SectionScheduleGuard.requireCampusWrite(v1)).getCode());
        for (int supported : List.of(2, 3)) {
            var schedule = ExamSchedule.builder().policyVersion(supported).build();
            assertTrue(SectionScheduleGuard.isSectionPolicy(schedule));
            assertDoesNotThrow(() -> SectionScheduleGuard.requireCampusWrite(schedule));
        }
        for (int invalid : List.of(0, -1, 4, Integer.MAX_VALUE)) {
            var schedule = ExamSchedule.builder().policyVersion(invalid).build();
            var session = ExamSession.builder().examSchedule(schedule).build();
            assertFalse(SectionScheduleGuard.isSectionPolicy(schedule));
            assertEquals(409, assertThrows(BusinessException.class,
                    () -> SectionScheduleGuard.requireSupportedPolicy(schedule)).getCode());
            assertEquals(409, assertThrows(BusinessException.class,
                    () -> SectionScheduleGuard.requireCampusWrite(schedule)).getCode());
            assertEquals(409, assertThrows(BusinessException.class,
                    () -> SectionScheduleGuard.requireComplete(schedule, List.of(), List.of())).getCode());
            assertEquals(409, assertThrows(BusinessException.class,
                    () -> SectionScheduleGuard.requireTeachingTeam(session, null, List.of())).getCode());
        }
    }

    private static ScheduleRequestDTO.ScheduleRequestDTOBuilder baseRequest() {
        return ScheduleRequestDTO.builder().academicTerm("QA-MCQ").startDate(START).endDate(END);
    }
}
