package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.SolverProgressEvent;
import com.ess.modules.solver.optimizer.BottleneckItemDTO;
import com.ess.modules.solver.optimizer.ScheduleOptimizationService;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SolverStatusContractTest {

    @Mock
    private ScheduleOptimizationService scheduleOptimizationService;

    @InjectMocks
    private SolverProgressServiceImpl solverProgressService;

    @Test
    @DisplayName("Phase 4: Hợp đồng trạng thái cuối COMPLETED giữa job result và progress snapshot luôn khớp")
    void terminalCompletedStatusMatchesBetweenJobAndSnapshot() {
        AlgorithmResultDTO job = AlgorithmResultDTO.builder()
                .jobId("JOB-COMP-1")
                .scheduleId(30L)
                .scheduleIds(List.of(30L, 31L, 32L))
                .status("COMPLETED")
                .executionTimeMillis(4_000L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-COMP-1")).thenReturn(job);

        SolverProgressEvent snapshot = solverProgressService.getProgressSnapshot("JOB-COMP-1");

        assertEquals(job.getStatus(), snapshot.getStatus());
        assertEquals(100, snapshot.getPercent());
        assertEquals(List.of(30L, 31L, 32L), job.getScheduleIds());
    }

    @Test
    @DisplayName("Phase 4: Hợp đồng trạng thái cuối INFEASIBLE giữa SSE/progress và job result luôn khớp (không đổi sang FAILED)")
    void terminalInfeasibleStatusMatchesBetweenJobAndSnapshot() {
        AlgorithmResultDTO job = AlgorithmResultDTO.builder()
                .jobId("JOB-INF-1")
                .status("INFEASIBLE")
                .hardViolations(2)
                .bottlenecks(List.of(
                        BottleneckItemDTO.builder()
                                .severity("ERROR")
                                .subjectCode("IT001")
                                .message("Thiếu lượt coi thi")
                                .build()
                ))
                .executionTimeMillis(1_200L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-INF-1")).thenReturn(job);

        SolverProgressEvent snapshot = solverProgressService.getProgressSnapshot("JOB-INF-1");

        assertEquals(job.getStatus(), snapshot.getStatus());
        assertEquals("INFEASIBLE", snapshot.getStatus());
        assertNotNull(snapshot.getErrorMessage());
    }

    @Test
    @DisplayName("Phase 4: Hợp đồng trạng thái cuối FAILED giữa job result và progress snapshot luôn khớp")
    void terminalFailedStatusMatchesBetweenJobAndSnapshot() {
        AlgorithmResultDTO job = AlgorithmResultDTO.builder()
                .jobId("JOB-FAIL-1")
                .status("FAILED")
                .executionTimeMillis(500L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-FAIL-1")).thenReturn(job);

        SolverProgressEvent snapshot = solverProgressService.getProgressSnapshot("JOB-FAIL-1");

        assertEquals(job.getStatus(), snapshot.getStatus());
        assertEquals("FAILED", snapshot.getStatus());
    }
}
