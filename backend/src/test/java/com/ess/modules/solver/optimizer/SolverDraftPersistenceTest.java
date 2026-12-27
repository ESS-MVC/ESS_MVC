package com.ess.modules.solver.optimizer;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SolverDraftPersistenceTest {
    @Test
    void mapsExactlyOneCandidateBeforeTheExistingRepositoryWrite() {
        var repository = mock(ExamScheduleRepository.class);
        var draft = ExamSchedule.builder().academicTerm("HK1").build();
        var persisted = ExamSchedule.builder().id(43L).build();
        var scheduled = ExamSession.builder().examSchedule(draft).build();
        when(repository.save(draft)).thenAnswer(invocation -> {
            ExamSchedule actual = invocation.getArgument(0);
            assertSame(draft, actual);
            assertEquals("DRAFT", actual.getStatus());
            assertEquals(94.2, actual.getFitnessScore());
            assertEquals("M02,M01", actual.getRequestedSubjectCodes());
            assertEquals(List.of(scheduled), actual.getExamSessions());
            assertSame(draft, scheduled.getExamSchedule());
            return persisted;
        });

        assertEquals(43L, SolverDraftPersistence.save(
                repository, draft, "DRAFT", 94.2, "M02,M01", List.of(scheduled)));
        verify(repository).save(draft);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void preservesInfeasibleMetadataAndTheOriginalIdFallback() {
        var repository = mock(ExamScheduleRepository.class);
        var candidate = ExamSchedule.builder().id(71L).build();

        assertEquals(71L, SolverDraftPersistence.save(
                repository, candidate, "INFEASIBLE", 10.0, null, List.of()));
        assertEquals("INFEASIBLE", candidate.getStatus());
        assertEquals(10.0, candidate.getFitnessScore());
        assertNull(candidate.getRequestedSubjectCodes());
        assertTrue(candidate.getExamSessions().isEmpty());
        verify(repository).save(candidate);
        verifyNoMoreInteractions(repository);
    }
}
