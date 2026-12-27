package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.SolverProgressEvent;
import com.ess.modules.solver.optimizer.SolverJobStatusLookup;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Service
@RequiredArgsConstructor
public class SolverProgressServiceImpl implements SolverProgressService {

    private static final long SSE_TIMEOUT_MS = 180_000L;

    private final SolverJobStatusLookup solverJobStatusLookup;
    private volatile Map<String, SolverProgressEvent> progressCache = new ConcurrentHashMap<>();
    private final Map<String, List<SseEmitter>> emittersByJob = new ConcurrentHashMap<>();

    void evictRestoredDatabaseProjections() {
        progressCache = new ConcurrentHashMap<>();
    }

    @Override
    public SolverProgressEvent getProgressSnapshot(String jobId) {
        // Hold this cache generation: restore may replace it while the durable read is in flight.
        var cache = progressCache;
        SolverProgressEvent cached = cache.get(jobId);
        if (cached != null && isTerminalStatus(cached.getStatus())) {
            return cached;
        }
        AlgorithmResultDTO result = solverJobStatusLookup.getJobStatus(jobId);
        SolverProgressEvent snapshot = mapAlgorithmResult(jobId, result);
        if (isTerminalStatus(snapshot.getStatus())) {
            publishProgress(snapshot, cache);
        }
        // A local worker may have published another step (or the terminal result) during the read.
        return cache.getOrDefault(jobId, snapshot);
    }

    @EventListener
    public void onSolverProgressEvent(SolverProgressEvent event) {
        publishProgress(event);
    }

    @Override
    public void publishProgress(SolverProgressEvent event) {
        publishProgress(event, progressCache);
    }

    private void publishProgress(SolverProgressEvent event, Map<String, SolverProgressEvent> cache) {
        if (event == null || event.getJobId() == null) {
            return;
        }
        int clampedPercent = Math.min(100, Math.max(0, event.getPercent()));
        event.setPercent(clampedPercent);
        SolverProgressEvent latest = cache.compute(event.getJobId(),
                (id, previous) -> previous != null && isTerminalStatus(previous.getStatus()) ? previous : event);
        if (latest != event || cache != progressCache) {
            return;
        }

        List<SseEmitter> emitters = emittersByJob.get(event.getJobId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        boolean terminal = isTerminalStatus(event.getStatus());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(event));
                if (terminal) {
                    emitter.complete();
                }
            } catch (IOException ex) {
                log.debug("SSE client disconnected for job {}: {}", event.getJobId(), ex.getMessage());
                removeEmitter(event.getJobId(), emitter);
            }
        }
        if (terminal) {
            emittersByJob.remove(event.getJobId());
        }
    }

    @Override
    public SseEmitter subscribe(String jobId) {
        SolverProgressEvent snapshot = getProgressSnapshot(jobId);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);

        emittersByJob.computeIfAbsent(jobId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> removeEmitter(jobId, emitter));
        emitter.onTimeout(() -> removeEmitter(jobId, emitter));
        emitter.onError(err -> removeEmitter(jobId, emitter));

        try {
            emitter.send(SseEmitter.event().name("progress").data(snapshot));
            if (isTerminalStatus(snapshot.getStatus())) {
                emitter.complete();
            }
        } catch (IOException ex) {
            removeEmitter(jobId, emitter);
        }

        return emitter;
    }

    private SolverProgressEvent mapAlgorithmResult(String jobId, AlgorithmResultDTO result) {
        String status = result.getStatus() == null ? "PROCESSING" : result.getStatus();
        long elapsedSeconds = Math.max(0L, result.getExecutionTimeMillis() / 1000L);

        return switch (status) {
            case "COMPLETED" -> SolverProgressEvent.builder()
                    .jobId(jobId)
                    .percent(100)
                    .currentStep("Hoàn tất xếp lịch thi")
                    .elapsedSeconds(elapsedSeconds)
                    .estimatedRemainingSeconds(0)
                    .status("COMPLETED")
                    .errorMessage(null)
                    .build();
            case "INFEASIBLE" -> {
                int bottleneckCount = result.getBottlenecks() != null ? result.getBottlenecks().size() : result.getHardViolations();
                yield SolverProgressEvent.builder()
                        .jobId(jobId)
                        .percent(0)
                        .currentStep("Dừng an toàn do bài toán Infeasible (thiếu tài nguyên)")
                        .elapsedSeconds(elapsedSeconds)
                        .estimatedRemainingSeconds(0)
                        .status("INFEASIBLE")
                        .errorMessage("Bài toán không có nghiệm (Infeasible): phát hiện "
                                + bottleneckCount + " điểm nghẽn phòng thi/giám thị. Khóa tác vụ đã được giải phóng.")
                        .build();
            }
            case "FAILED" -> SolverProgressEvent.builder()
                    .jobId(jobId)
                    .percent(0)
                    .currentStep("Thuật toán dừng do lỗi hoặc vượt thời gian xử lý")
                    .elapsedSeconds(elapsedSeconds)
                    .estimatedRemainingSeconds(0)
                    .status("FAILED")
                    .errorMessage("Không thể hoàn tất xếp lịch thi. Vui lòng kiểm tra điểm nghẽn dữ liệu và thử lại.")
                    .build();
            default -> SolverProgressEvent.builder()
                    .jobId(jobId)
                    .percent(45)
                    .currentStep("Tối ưu hóa phân phòng & gán cán bộ coi thi")
                    .elapsedSeconds(elapsedSeconds)
                    .estimatedRemainingSeconds(Math.max(5L, 30L - elapsedSeconds))
                    .status("PROCESSING")
                    .errorMessage(null)
                    .build();
        };
    }

    private boolean isTerminalStatus(String status) {
        return "COMPLETED".equalsIgnoreCase(status)
                || "FAILED".equalsIgnoreCase(status)
                || "INFEASIBLE".equalsIgnoreCase(status);
    }

    private void removeEmitter(String jobId, SseEmitter emitter) {
        List<SseEmitter> list = emittersByJob.get(jobId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByJob.remove(jobId);
            }
        }
    }
}
