package com.ess.modules.schedule.service;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.dto.SolverProgressEvent;
import com.ess.modules.solver.optimizer.ScheduleOptimizationService;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SolverProgressServiceTest {

    @Mock
    private ScheduleOptimizationService scheduleOptimizationService;

    @InjectMocks
    private SolverProgressServiceImpl solverProgressService;

    @Test
    @DisplayName("Trả về snapshot 100% khi tác vụ xếp lịch đã COMPLETED")
    void getProgressSnapshot_CompletedJob_Returns100Percent() {
        AlgorithmResultDTO completed = AlgorithmResultDTO.builder()
                .jobId("JOB-100")
                .status("COMPLETED")
                .executionTimeMillis(12_000L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-100")).thenReturn(completed);

        SolverProgressEvent event = solverProgressService.getProgressSnapshot("JOB-100");

        assertEquals("JOB-100", event.getJobId());
        assertEquals(100, event.getPercent());
        assertEquals("COMPLETED", event.getStatus());
        assertEquals(12L, event.getElapsedSeconds());
        assertEquals(0L, event.getEstimatedRemainingSeconds());
        assertNull(event.getErrorMessage());
    }

    @Test
    @DisplayName("Trả về trạng thái FAILED kèm nguyên nhân khi thuật toán gặp lỗi")
    void getProgressSnapshot_FailedJob_ReturnsErrorMessage() {
        AlgorithmResultDTO failed = AlgorithmResultDTO.builder()
                .jobId("JOB-ERR")
                .status("FAILED")
                .executionTimeMillis(8_000L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-ERR")).thenReturn(failed);

        SolverProgressEvent event = solverProgressService.getProgressSnapshot("JOB-ERR");

        assertEquals("FAILED", event.getStatus());
        assertNotNull(event.getErrorMessage());
        assertEquals(0, event.getPercent());
    }

    @Test
    @DisplayName("Đẩy tiến trình 0 -> 100% qua publishProgress và subscribe SSE thành công")
    void publishProgress_AndSubscribe_UpdatesCacheAndReturnsEmitter() {
        AlgorithmResultDTO running = AlgorithmResultDTO.builder()
                .jobId("JOB-RUN")
                .status("PROCESSING")
                .executionTimeMillis(4_000L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-RUN")).thenReturn(running);

        SseEmitter emitter = solverProgressService.subscribe("JOB-RUN");
        assertNotNull(emitter);

        SolverProgressEvent midEvent = SolverProgressEvent.builder()
                .jobId("JOB-RUN")
                .percent(75)
                .currentStep("Gán cán bộ coi thi")
                .elapsedSeconds(9L)
                .estimatedRemainingSeconds(3L)
                .status("PROCESSING")
                .build();
        solverProgressService.publishProgress(midEvent);

        SolverProgressEvent cached = solverProgressService.getProgressSnapshot("JOB-RUN");
        assertEquals(75, cached.getPercent());
        assertEquals("Gán cán bộ coi thi", cached.getCurrentStep());
    }

    @Test
    @DisplayName("Trả về trạng thái INFEASIBLE kèm cảnh báo Infeasible khi bài toán thiếu tài nguyên")
    void getProgressSnapshot_InfeasibleJob_ReturnsFailedWithBottleneckMessage() {
        AlgorithmResultDTO infeasible = AlgorithmResultDTO.builder()
                .jobId("JOB-INF")
                .status("INFEASIBLE")
                .hardViolations(3)
                .executionTimeMillis(2_000L)
                .build();
        when(scheduleOptimizationService.getJobStatus("JOB-INF")).thenReturn(infeasible);

        SolverProgressEvent event = solverProgressService.getProgressSnapshot("JOB-INF");

        assertEquals("INFEASIBLE", event.getStatus());
        assertEquals(0, event.getPercent());
        assertNotNull(event.getErrorMessage());
        assertTrue(event.getErrorMessage().contains("Infeasible"));
    }

    @Test
    @DisplayName("Nhận sự kiện SolverProgressEvent qua EventListener và cập nhật snapshot tức thì")
    void onSolverProgressEvent_updatesCachedProgressSnapshot() {
        SolverProgressEvent incoming = SolverProgressEvent.builder()
                .jobId("JOB-EVT")
                .percent(30)
                .currentStep("Nạp dữ liệu môn thi, phòng thi & ràng buộc")
                .elapsedSeconds(2L)
                .estimatedRemainingSeconds(18L)
                .status("PROCESSING")
                .build();

        when(scheduleOptimizationService.getJobStatus(incoming.getJobId())).thenReturn(AlgorithmResultDTO.builder()
                .jobId(incoming.getJobId()).status("PROCESSING").build());
        solverProgressService.onSolverProgressEvent(incoming);

        SolverProgressEvent snapshot = solverProgressService.getProgressSnapshot("JOB-EVT");
        assertEquals(30, snapshot.getPercent());
        assertEquals("Nạp dữ liệu môn thi, phòng thi & ràng buộc", snapshot.getCurrentStep());
        assertEquals("PROCESSING", snapshot.getStatus());
    }

    @Test
    void authoritativeFailureSupersedesRunningCacheAndLateEventsCannotReviveIt() {
        String jobId = "JOB-REMOTE";
        solverProgressService.publishProgress(SolverProgressEvent.builder().jobId(jobId)
                .percent(45).status("PROCESSING").build());
        when(scheduleOptimizationService.getJobStatus(jobId)).thenReturn(AlgorithmResultDTO.builder()
                .jobId(jobId).status("FAILED").build());

        assertEquals("FAILED", solverProgressService.getProgressSnapshot(jobId).getStatus());
        solverProgressService.publishProgress(SolverProgressEvent.builder().jobId(jobId)
                .percent(99).status("PROCESSING").build());
        assertEquals("FAILED", solverProgressService.getProgressSnapshot(jobId).getStatus());
        assertEquals(0, solverProgressService.getProgressSnapshot(jobId).getPercent());
    }

    @Test
    void stalePollCannotRefillCacheAfterRestoreAndRemovedJobStays404() {
        String jobId = "JOB-OLD-IMAGE";
        solverProgressService.publishProgress(SolverProgressEvent.builder().jobId(jobId)
                .percent(15).status("PROCESSING").build());
        when(scheduleOptimizationService.getJobStatus(jobId))
                .thenAnswer(invocation -> {
                    // Simulate a restore evicting the projections while this old-image read finishes.
                    solverProgressService.evictRestoredDatabaseProjections();
                    return AlgorithmResultDTO.builder().jobId(jobId).status("FAILED").build();
                })
                .thenThrow(new ResourceNotFoundException("Synthetic job absent in restored database"));

        assertEquals("FAILED", solverProgressService.getProgressSnapshot(jobId).getStatus());
        assertThrows(ResourceNotFoundException.class, () -> solverProgressService.getProgressSnapshot(jobId));
    }

    @Test
    void newerTerminalEventWinsWhileDurableReadReturnsPriorProcessing() {
        String jobId = "JOB-DURABLE-RACE";
        solverProgressService.publishProgress(SolverProgressEvent.builder().jobId(jobId)
                .percent(15).status("PROCESSING").build());
        when(scheduleOptimizationService.getJobStatus(jobId)).thenAnswer(invocation -> {
            solverProgressService.publishProgress(SolverProgressEvent.builder().jobId(jobId)
                    .percent(100).status("COMPLETED").build());
            return AlgorithmResultDTO.builder().jobId(jobId).status("PROCESSING").build();
        });

        var snapshot = solverProgressService.getProgressSnapshot(jobId);
        assertEquals("COMPLETED", snapshot.getStatus());
        assertEquals(100, snapshot.getPercent());
    }

}
