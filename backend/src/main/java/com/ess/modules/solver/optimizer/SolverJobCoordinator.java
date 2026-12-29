package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.dto.SolverProgressEvent;
import com.ess.modules.solver.entity.SolverJob;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/** Owns admission, lease/dispatch, budgeted execution, terminal publication and durable job lookup.
 * The supplied bounded solver runs in the transaction owned here; placement and draft format stay outside.
 */
@Slf4j
final class SolverJobCoordinator {

    static final int MAX_JOB_SECONDS = SolverJobStore.LEASE_SECONDS;

    @FunctionalInterface
    interface BoundedSolver {
        AlgorithmResultDTO solve(String jobId, ScheduleRequestDTO request, long deadline);
    }

    private final RoomRepository roomRepository;
    private final SubjectRepository subjectRepository;
    private final Map<String, AlgorithmResultDTO> jobRegistry = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Void>> jobFutures = new ConcurrentHashMap<>();
    private final Set<String> activeTerms = Collections.synchronizedSet(new HashSet<>());

    private SolverJobRepository solverJobRepository;
    private SolverJobStore jobStore;
    private TransactionTemplate transactionTemplate;
    private ApplicationEventPublisher eventPublisher;
    private LocalSolverRestoreGate localRestoreGate;

    SolverJobCoordinator(RoomRepository rooms, SubjectRepository subjects, SolverJobRepository repository,
            SolverJobStore store, TransactionTemplate transactions, ApplicationEventPublisher events,
            LocalSolverRestoreGate restoreGate) {
        this.roomRepository = Objects.requireNonNull(rooms);
        this.subjectRepository = Objects.requireNonNull(subjects);
        this.solverJobRepository = Objects.requireNonNull(repository);
        this.jobStore = Objects.requireNonNull(store);
        this.transactionTemplate = Objects.requireNonNull(transactions);
        this.eventPublisher = Objects.requireNonNull(events);
        this.localRestoreGate = Objects.requireNonNull(restoreGate);
    }

    /** Compatibility for explicitly constructed, isolated algorithm tests, never used by Spring wiring. */
    SolverJobCoordinator(RoomRepository rooms, SubjectRepository subjects) {
        this.roomRepository = rooms;
        this.subjectRepository = subjects;
        this.localRestoreGate = new LocalSolverRestoreGate();
    }

    void setSolverJobRepository(SolverJobRepository repository) { solverJobRepository = repository; }
    void setSolverJobStore(SolverJobStore store) { jobStore = store; }
    void setTransactionTemplate(TransactionTemplate transactions) { transactionTemplate = transactions; }
    void setEventPublisher(ApplicationEventPublisher events) { eventPublisher = events; }
    void setLocalSolverRestoreGate(LocalSolverRestoreGate gate) { localRestoreGate = gate; }

    LocalSolverRestoreGate.Lease acquireDirectJobLease() { return localRestoreGate.acquireJob(); }
    void evictRestoredDatabaseProjections() { jobRegistry.clear(); }

    void emitProgress(
            String jobId,
            int percent,
            String currentStep,
            long startTimeMs,
            long estimatedRemainingSeconds,
            String status,
            String errorMessage
    ) {
        if (eventPublisher == null || jobId == null) {
            return;
        }
        long elapsedSeconds = startTimeMs > 0 ? Math.max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L) : 0L;
        try {
            eventPublisher.publishEvent(SolverProgressEvent.builder()
                .jobId(jobId)
                .percent(percent)
                .currentStep(currentStep)
                .elapsedSeconds(elapsedSeconds)
                .estimatedRemainingSeconds(Math.max(0L, estimatedRemainingSeconds))
                .status(status)
                .errorMessage(errorMessage)
                .build());
        } catch (RuntimeException listenerFailure) {
            // Progress delivery is observational. It must not strand or roll back a job.
            log.warn("Could not deliver solver progress for job {}", jobId, listenerFailure);
        }
    }

    int recoverStaleJobs() {
        if (jobStore != null) return jobStore.recoverExpired();
        if (solverJobRepository == null) {
            return 0;
        }
        List<SolverJob> staleJobs = solverJobRepository.findByStatus("PROCESSING");
        if (staleJobs == null || staleJobs.isEmpty()) {
            return 0;
        }
        for (SolverJob job : staleJobs) {
            job.setStatus("FAILED");
            job.setErrorMessage(
                    "Crash Recovery: Hệ thống khởi động lại trong khi tác vụ đang chạy. Đã tự động giải phóng khóa.");
            job.setCompletedAt(LocalDateTime.now());
            solverJobRepository.save(job);
            activeTerms.remove(job.getAcademicTerm());
            log.warn("[Crash Recovery] Đã chuyển Job treo {} (học kỳ {}) sang FAILED và giải phóng khóa.",
                    job.getJobId(), job.getAcademicTerm());
        }
        return staleJobs.size();
    }

    String queueAutoScheduling(ScheduleRequestDTO req,
            Function<Runnable, CompletableFuture<Void>> dispatcher, BoundedSolver solver,
            BottleneckAnalysisService bottlenecks) {
        return queueAutoScheduling(req, dispatcher, solver, bottlenecks, false);
    }

    String queueAutoScheduling(ScheduleRequestDTO req,
            Function<Runnable, CompletableFuture<Void>> dispatcher, BoundedSolver solver,
            BottleneckAnalysisService bottlenecks, boolean v2) {
        ScheduleRequestDTO snapshot = snapshotRequest(req);
        validateRequestShape(snapshot);
        int mcq = ExamStaffingPolicy.normalizeMcqProctors(snapshot.getMcqProctors());
        if (mcq == 2 && !v2)
            throw new BusinessException(409, "Chế độ trắc nghiệm 2 giám thị yêu cầu chính sách Campus.");
        var work = new LocalWorkerLease(localRestoreGate.acquireJob());
        try {
            return admitAndDispatch(snapshot, work, dispatcher, solver, bottlenecks, v2);
        } finally {
            work.releaseIfNotSubmitted();
        }
    }

    /** Copy the request before admission/dispatch, including lists with invalid/null IDs
     * so existing catalog validation retains its precise diagnostics. Null MCQ remains the
     * immutable historical/default choice (1), not a mutable global setting. */
    static ScheduleRequestDTO snapshotRequest(ScheduleRequestDTO req) {
        Objects.requireNonNull(req, "schedule request");
        return ScheduleRequestDTO.builder()
                .academicTerm(req.getAcademicTerm()).startDate(req.getStartDate()).endDate(req.getEndDate())
                .organizingFacultyId(req.getOrganizingFacultyId())
                .subjectIds(req.getSubjectIds() == null ? null : Collections.unmodifiableList(new ArrayList<>(req.getSubjectIds())))
                .availableRoomIds(req.getAvailableRoomIds() == null ? null : Collections.unmodifiableList(new ArrayList<>(req.getAvailableRoomIds())))
                .populationSize(req.getPopulationSize()).maxGenerations(req.getMaxGenerations())
                .solutionCount(req.getSolutionCount()).mcqProctors(req.getMcqProctors()).build();
    }

    private static void validateRequestShape(ScheduleRequestDTO req) {
        if (req.getAcademicTerm() == null || req.getAcademicTerm().isBlank() || req.getStartDate() == null
                || req.getEndDate() == null) {
            throw new BusinessException("Học kỳ và khung thời gian bắt đầu - kết thúc không được để trống");
        }
        if (req.getAcademicTerm().trim().length() > 50) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Mã học kỳ không được vượt quá 50 ký tự");
        }
        if (req.getEndDate().isBefore(req.getStartDate())) {
            throw new BusinessException("Ngày kết thúc không được trước ngày bắt đầu kỳ thi");
        }
        if (req.getPopulationSize() != null && req.getPopulationSize() < 1) {
            throw new BusinessException("Kích thước quần thể phải lớn hơn hoặc bằng 1");
        }
        if (req.getMaxGenerations() != null && req.getMaxGenerations() < 1) {
            throw new BusinessException("Số thế hệ tối đa phải lớn hơn hoặc bằng 1");
        }
        if (req.getSolutionCount() != null && req.getSolutionCount() < 1) {
            throw new BusinessException("Số phương án lịch thi phải lớn hơn hoặc bằng 1");
        }
    }

    private String admitAndDispatch(ScheduleRequestDTO req, LocalWorkerLease work,
            Function<Runnable, CompletableFuture<Void>> dispatcher, BoundedSolver solver,
            BottleneckAnalysisService bottlenecks, boolean v2) {
        if (req.getSubjectIds() != null && !req.getSubjectIds().isEmpty() && subjectRepository != null) {
            List<Long> missingIds = missingRequestedSubjects(req.getSubjectIds(), subjectRepository.findAll());
            if (!missingIds.isEmpty()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST.value(), missingSubjectsDiagnostic(missingIds));
            }
        }
        if (req.getAvailableRoomIds() != null && !req.getAvailableRoomIds().isEmpty() && roomRepository != null) {
            Set<Long> existingRoomIds = new HashSet<>();
            for (Room r : roomRepository.findAll()) {
                if (r.getId() != null && r.isActive())
                    existingRoomIds.add(r.getId());
            }
            List<Long> missingRooms = req.getAvailableRoomIds().stream()
                    .filter(id -> id == null || !existingRoomIds.contains(id))
                    .toList();
            if (!missingRooms.isEmpty()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                        "Không tìm thấy phòng thi hoạt động với ID: " + missingRooms);
            }
        }

        String academicTerm = req.getAcademicTerm().strip();
        String termKey = normalizedTermKey(academicTerm);
        boolean acquiredInMemory = jobStore != null || activeTerms.add(termKey);
        if (!acquiredInMemory) {
            throw new BusinessException(
                    HttpStatus.CONFLICT.value(),
                    "Đang có một tiến trình xếp lịch chạy ngầm cho học kỳ " + req.getAcademicTerm()
                            + ". Vui lòng đợi hoàn tất!");
        }
        String jobId = "JOB-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        try {
            if (jobStore != null) {
                if (transactionTemplate == null || transactionTemplate.getTransactionManager() == null) {
                    throw new IllegalStateException("Solver requires the draft transaction manager before admission");
                }
                if (!jobStore.reserve(academicTerm, jobId)) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Đang có một tiến trình xếp lịch chạy ngầm cho học kỳ " + academicTerm
                                    + ". Vui lòng đợi hoàn tất!");
                }
            } else if (solverJobRepository != null) {
                if (solverJobRepository.existsByAcademicTermAndStatus(academicTerm, "PROCESSING")) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Đang có một tiến trình xếp lịch chạy ngầm cho học kỳ " + academicTerm
                                    + ". Vui lòng đợi hoàn tất!");
                }
                solverJobRepository.save(SolverJob.builder()
                        .jobId(jobId)
                        .academicTerm(academicTerm)
                        .status("PROCESSING")
                        .progressPercent(5)
                        .build());
            }
        } catch (RuntimeException failure) {
            activeTerms.remove(termKey);
            throw failure;
        }

        AlgorithmResultDTO initialStatus = AlgorithmResultDTO.builder()
                .jobId(jobId)
                .status("PROCESSING")
                .fitnessScore(0.0)
                .hardViolations(0)
                .softPenalties(0.0)
                .executionTimeMillis(0)
                .remainingConflicts(Collections.emptyList())
                .build();
        jobRegistry.put(jobId, initialStatus);
        long queuedAt = System.currentTimeMillis();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(MAX_JOB_SECONDS);
        emitProgress(jobId, 5, "Khởi tạo tác vụ xếp lịch ngầm", queuedAt, 25L, "PROCESSING", null);

        CompletableFuture<Void> future;
        try {
            future = dispatcher.apply(
                    () -> work.finishAsOwner(() -> executeAcceptedJob(req, termKey, jobId, deadline, solver, bottlenecks, v2)));
            work.markSubmitted();
        } catch (RuntimeException dispatchFailure) {
            try {
                failAcceptedJob(jobId, queuedAt, dispatchFailure);
            } finally {
                activeTerms.remove(termKey);
            }
            throw dispatchFailure;
        }
        jobFutures.put(jobId, future);
        future.whenComplete((ignored, ex) -> {
            try {
                if (future.isCancelled()) {
                    // Cancellation can win before the worker starts. If it is already running,
                    // CompletableFuture cancellation does not stop it or release its lease.
                    work.finishAsOwner(() -> {
                        try {
                            failAcceptedJob(jobId, queuedAt, new CancellationException("Tác vụ xếp lịch đã bị hủy."));
                        } finally {
                            activeTerms.remove(termKey);
                        }
                    });
                }
            } finally {
                jobFutures.remove(jobId, future);
            }
        });
        return jobId;
    }

    private static final class LocalWorkerLease {
        private final LocalSolverRestoreGate.Lease lease;
        private final AtomicBoolean executionClaimed = new AtomicBoolean();
        private boolean submitted; // owned by the request thread until dispatch succeeds

        private LocalWorkerLease(LocalSolverRestoreGate.Lease lease) {
            this.lease = lease;
        }

        void markSubmitted() {
            submitted = true;
        }

        void releaseIfNotSubmitted() {
            if (!submitted) lease.close();
        }

        void finishAsOwner(Runnable operation) {
            if (!executionClaimed.compareAndSet(false, true)) return;
            try {
                operation.run();
            } finally {
                lease.close();
            }
        }
    }

    private void executeAcceptedJob(ScheduleRequestDTO req, String termKey, String jobId, long deadline,
            BoundedSolver solver, BottleneckAnalysisService bottleneckAnalysisService, boolean v2) {
            long startTime = System.currentTimeMillis();
            try {
                log.info("Bắt đầu thực thi thuật toán xếp lịch ngầm cho JobId: {}", jobId);
                emitProgress(jobId, 15, "Kiểm tra điểm nghẽn tài nguyên đầu vào", startTime, 22L, "PROCESSING", null);

                List<BottleneckItemDTO> bottlenecks = withinBudget(deadline, true, () ->
                        bottleneckAnalysisService != null ? bottleneckAnalysisService.analyzeBottlenecks(req)
                                : Collections.emptyList());

                if (bottleneckAnalysisService != null
                        && bottleneckAnalysisService.hasInfeasibleBottlenecks(bottlenecks)) {
                    int errorCount = (int) bottlenecks.stream()
                            .filter(b -> BottleneckAnalysisService.SEVERITY_ERROR.equalsIgnoreCase(b.getSeverity()))
                            .count();
                    long elapsed = System.currentTimeMillis() - startTime;
                    AlgorithmResultDTO infeasibleResult = AlgorithmResultDTO.builder()
                            .jobId(jobId)
                            .status("INFEASIBLE")
                            .fitnessScore(0.0)
                            .hardViolations(errorCount)
                            .softPenalties(0.0)
                            .executionTimeMillis(elapsed)
                            .remainingConflicts(Collections.emptyList())
                            .bottlenecks(bottlenecks)
                            .build();
                    String bottleneckSummary = bottlenecks.stream()
                            .filter(b -> BottleneckAnalysisService.SEVERITY_ERROR.equalsIgnoreCase(b.getSeverity()))
                            .map(BottleneckItemDTO::getMessage)
                            .filter(Objects::nonNull)
                            .limit(3)
                            .reduce((a, b) -> a + "; " + b)
                            .orElse("Phát hiện " + errorCount + " điểm nghẽn tài nguyên Infeasible");
                    // Persist DB job record BEFORE publishing terminal status so callers reading
                    // solver_jobs see final state.
                    withinBudget(deadline, false, () -> {
                        persistTerminal(jobId, "INFEASIBLE", infeasibleResult, elapsed, bottleneckSummary);
                        return null;
                    });
                    jobRegistry.put(jobId, infeasibleResult);
                    emitProgress(jobId, 0, "Dừng an toàn do bài toán Infeasible (thiếu tài nguyên)", startTime, 0L, "INFEASIBLE", bottleneckSummary);
                    log.warn("Dừng an toàn Solver cho JobId {} do phát hiện {} điểm nghẽn Infeasible", jobId,
                            errorCount);
                    return;
                }

                emitProgress(jobId, 30, "Nạp dữ liệu môn thi, phòng thi & ràng buộc", startTime, 18L, "PROCESSING", null);
                JobCompletion completion = withinBudget(deadline, false, v2,
                        () -> completeSolverJob(jobId, req, deadline, startTime, bottlenecks, solver));
                AlgorithmResultDTO result = completion.result();
                String finalStatus = result.getStatus();
                long elapsed = result.getExecutionTimeMillis();
                jobRegistry.put(jobId, result);
                if ("COMPLETED".equals(finalStatus)) {
                    emitProgress(jobId, 100, "Hoàn tất xếp lịch thi", startTime, 0L, "COMPLETED", null);
                } else {
                    emitProgress(jobId, 0, "Dừng an toàn do bài toán Infeasible (thiếu tài nguyên)",
                            startTime, 0L, "INFEASIBLE", completion.errorMessage());
                }
                log.info("Hoàn tất thuật toán xếp lịch ngầm cho JobId: {} ({}) sau {} ms", jobId, finalStatus, elapsed);
            } catch (RuntimeException failure) {
                failAcceptedJob(jobId, startTime, failure);
            } finally {
                // Only the owner releases once, after its persistence and events are finished.
                activeTerms.remove(termKey);
            }
    }

    private record JobCompletion(AlgorithmResultDTO result, String errorMessage) {}

    private JobCompletion completeSolverJob(String jobId, ScheduleRequestDTO req, long deadline, long startTime,
                                             List<BottleneckItemDTO> bottlenecks, BoundedSolver solver) {
                AlgorithmResultDTO result = solver.solve(jobId, req, deadline);
                long elapsed = System.currentTimeMillis() - startTime;
                result.setExecutionTimeMillis(elapsed);
                result.setBottlenecks(bottlenecks);
                String finalStatus = "INFEASIBLE".equalsIgnoreCase(result.getStatus()) ? "INFEASIBLE" : "COMPLETED";
                result.setStatus(finalStatus);
                String errMsg = null;
                if ("INFEASIBLE".equals(finalStatus)) {
                    String detail = result.getRemainingConflicts() != null && !result.getRemainingConflicts().isEmpty()
                            ? result.getRemainingConflicts().stream()
                                    .map(Conflict::getDescription)
                                    .filter(Objects::nonNull)
                                    .limit(3)
                                    .reduce((a, b) -> a + "; " + b)
                                    .orElse("")
                            : "";
                    errMsg = detail.isEmpty()
                            ? "Không thể xếp đủ toàn bộ môn học với tài nguyên phòng/ca/giám thị hiện tại (vi phạm: "
                                    + result.getHardViolations() + ")"
                            : detail;
                }
                requireJobBudget(deadline);
                persistTerminal(jobId, finalStatus, result, elapsed, errMsg);
                return new JobCompletion(result, errMsg);
    }

    private void persistTerminal(String jobId, String status, AlgorithmResultDTO result, long elapsed, String error) {
        if (jobStore != null) {
            jobStore.complete(jobId, status, result, elapsed, error);
        } else {
            updateSolverJobRecord(jobId, status, 100, result, elapsed, error);
        }
    }

    private void failAcceptedJob(String jobId, long startTime, RuntimeException failure) {
        long elapsed = System.currentTimeMillis() - startTime;
        log.error("Lỗi khi chạy thuật toán xếp lịch ngầm cho JobId: {}", jobId, failure);
        AlgorithmResultDTO failed = AlgorithmResultDTO.builder()
                .jobId(jobId).status("FAILED").executionTimeMillis(elapsed).build();
        try {
            if (jobStore != null) {
                if (!jobStore.fail(jobId, elapsed, failure.getMessage())) return;
            } else {
                updateSolverJobRecord(jobId, "FAILED", 0, failed, elapsed, failure.getMessage());
            }
        } catch (RuntimeException storageFailure) {
            log.error("Could not persist terminal failure of solver job {}", jobId, storageFailure);
            if (jobStore != null) return;
        }
        jobRegistry.put(jobId, failed);
        emitProgress(jobId, 0, "Thuật toán dừng do lỗi xử lý", startTime, 0L, "FAILED", failure.getMessage());
    }

    private static String normalizedTermKey(String term) {
        return term.strip().toUpperCase(Locale.ROOT);
    }

    static void requireJobBudget(long deadline) {
        if (Thread.currentThread().isInterrupted() || deadline - System.nanoTime() <= 0) {
            throw new BusinessException(HttpStatus.REQUEST_TIMEOUT.value(), "Tác vụ xếp lịch đã vượt thời gian cho phép.");
        }
    }

    private <T> T withinBudget(long deadline, boolean readOnly, Supplier<T> work) {
        return withinBudget(deadline, readOnly, false, work);
    }

    private <T> T withinBudget(long deadline, boolean readOnly, boolean v2, Supplier<T> work) {
        requireJobBudget(deadline);
        Supplier<T> bounded = () -> {
            T result = work.get();
            requireJobBudget(deadline);
            return result;
        };
        if (transactionTemplate == null || transactionTemplate.getTransactionManager() == null) {
            return bounded.get();
        }
        var tx = new TransactionTemplate(transactionTemplate.getTransactionManager(), transactionTemplate);
        tx.setReadOnly(readOnly);
        if (v2 && !readOnly) tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toSeconds(deadline - System.nanoTime())));
        return tx.execute(ignored -> bounded.get());
    }

    CompletableFuture<Void> getJobFuture(String jobId) {
        return jobFutures.getOrDefault(jobId, CompletableFuture.completedFuture(null));
    }

    boolean isTermLocked(String academicTerm) {
        return academicTerm != null && (jobStore != null
                ? jobStore.hasLiveTerm(academicTerm.strip())
                : activeTerms.contains(normalizedTermKey(academicTerm)));
    }

    AlgorithmResultDTO getJobStatus(String jobId) {
        AlgorithmResultDTO result = jobRegistry.get(jobId);
        if (jobStore == null && result != null) return result;
        if (jobStore != null) jobStore.expireJob(jobId);
        if (solverJobRepository != null) {
            Optional<SolverJob> persisted = solverJobRepository.findByJobId(jobId);
            if (persisted.isPresent()) {
                SolverJob job = persisted.get();
                if (result != null && Objects.equals(result.getStatus(), job.getStatus())
                        && Objects.equals(result.getScheduleId(), job.getScheduleId())) return result;
                return AlgorithmResultDTO.builder()
                        .jobId(job.getJobId())
                        .scheduleId(job.getScheduleId())
                        .status(job.getStatus())
                        .fitnessScore(job.getFitnessScore())
                        .hardViolations(job.getHardViolations())
                        .softPenalties(job.getSoftPenalties())
                        .executionTimeMillis(job.getExecutionTimeMillis())
                        .remainingConflicts(Collections.emptyList())
                        .build();
            }
        }
        throw new ResourceNotFoundException("Không tìm thấy tác vụ xếp lịch với mã: " + jobId);
    }

    static List<Long> missingRequestedSubjects(List<Long> requested, List<Subject> available) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = new HashSet<>();
        available.stream().map(Subject::getId).filter(Objects::nonNull).forEach(ids::add);
        return requested.stream().filter(id -> id == null || !ids.contains(id)).toList();
    }

    static String missingSubjectsDiagnostic(List<Long> missing) {
        return "Không tìm thấy môn học với ID: " + missing;
    }

    private void updateSolverJobRecord(String jobId, String status, int progress, AlgorithmResultDTO result,
            long elapsed, String error) {
        if (solverJobRepository == null)
            return;
        solverJobRepository.findByJobId(jobId).ifPresent(job -> {
            job.setStatus(status);
            job.setProgressPercent(progress);
            if (result != null) {
                if (result.getScheduleId() != null) {
                    job.setScheduleId(result.getScheduleId());
                }
                job.setFitnessScore(result.getFitnessScore());
                job.setHardViolations(result.getHardViolations());
                job.setSoftPenalties(result.getSoftPenalties());
            }
            job.setExecutionTimeMillis(elapsed);
            job.setErrorMessage(error);
            job.setCompletedAt(LocalDateTime.now());
            solverJobRepository.save(job);
        });
    }

}
