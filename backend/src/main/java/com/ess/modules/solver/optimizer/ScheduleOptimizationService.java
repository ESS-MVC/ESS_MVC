package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.constraint.service.TimeframePolicy;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.service.ExamBusyTimeSnapshot;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.StoredScheduleComparison;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;

import static com.ess.modules.solver.optimizer.SolverJobCoordinator.MAX_JOB_SECONDS;
import static com.ess.modules.solver.optimizer.SolverJobCoordinator.missingRequestedSubjects;
import static com.ess.modules.solver.optimizer.SolverJobCoordinator.missingSubjectsDiagnostic;
import static com.ess.modules.solver.optimizer.SolverJobCoordinator.requireJobBudget;

/** Scheduling algorithm and stable entry points; asynchronous job ownership is in SolverJobCoordinator. */
@Service
@Slf4j
public class ScheduleOptimizationService implements SolverJobCommands, SolverJobStatusLookup, SolverDraftScope {

    private final ExamScheduleRepository examScheduleRepository;
    private final RoomRepository roomRepository;
    private final SubjectRepository subjectRepository;
    private final InvigilatorRepository invigilatorRepository;
    private final HardConstraintValidator hardConstraintValidator;
    private final SubjectClusteringService subjectClusteringService;
    private final BottleneckAnalysisService bottleneckAnalysisService;
    private final SolverJobCoordinator jobs;
    private final StoredScheduleComparison storedComparison;
    @Autowired(required = false) private SectionAwareJobAdapter sectionAdapter;
    private final Map<Long, Set<String>> requestedSubjectCodesByScheduleId = new ConcurrentHashMap<>();

    private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private SoftConstraintEvaluator softConstraintEvaluator;
    private ConstraintConfigService constraintConfigService;
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private StudentEnrollmentRepository studentEnrollmentRepository;
    private StudentRepository studentRepository;

    @Autowired
    public ScheduleOptimizationService(
            ExamScheduleRepository examScheduleRepository, RoomRepository roomRepository,
            SubjectRepository subjectRepository, InvigilatorRepository invigilatorRepository,
            HardConstraintValidator hardConstraintValidator, SubjectClusteringService subjectClusteringService,
            BottleneckAnalysisService bottleneckAnalysisService, LecturerBusyTimeRepository busyTimes,
            SoftConstraintEvaluator softConstraints, ConstraintConfigService constraints,
            ExamTimeframeConfigRepository timeframe, StudentEnrollmentRepository enrollments,
            StudentRepository students, SolverJobRepository jobRepository, SolverJobStore jobStore,
            TransactionTemplate transactions, ApplicationEventPublisher events, LocalSolverRestoreGate restoreGate,
            StoredScheduleComparison storedComparison) {
        this.examScheduleRepository = Objects.requireNonNull(examScheduleRepository);
        this.roomRepository = Objects.requireNonNull(roomRepository);
        this.subjectRepository = Objects.requireNonNull(subjectRepository);
        this.invigilatorRepository = Objects.requireNonNull(invigilatorRepository);
        this.hardConstraintValidator = Objects.requireNonNull(hardConstraintValidator);
        this.subjectClusteringService = Objects.requireNonNull(subjectClusteringService);
        this.bottleneckAnalysisService = Objects.requireNonNull(bottleneckAnalysisService);
        this.lecturerBusyTimeRepository = Objects.requireNonNull(busyTimes);
        this.softConstraintEvaluator = Objects.requireNonNull(softConstraints);
        this.constraintConfigService = Objects.requireNonNull(constraints);
        this.examTimeframeConfigRepository = Objects.requireNonNull(timeframe);
        this.studentEnrollmentRepository = Objects.requireNonNull(enrollments);
        this.studentRepository = Objects.requireNonNull(students);
        this.storedComparison = Objects.requireNonNull(storedComparison);
        this.jobs = new SolverJobCoordinator(roomRepository, subjectRepository, jobRepository, jobStore,
                transactions, events, restoreGate);
    }

    // Compatibility for callers constructing focused algorithm/test fixtures without Spring.
    public ScheduleOptimizationService(ExamScheduleRepository examScheduleRepository,
            ExamSessionRepository unusedExamSessionRepository, RoomRepository roomRepository,
            SubjectRepository subjectRepository, InvigilatorRepository invigilatorRepository,
            HardConstraintValidator hardConstraintValidator, SubjectClusteringService subjectClusteringService,
            BottleneckAnalysisService bottleneckAnalysisService) {
        this.examScheduleRepository = examScheduleRepository;
        this.roomRepository = roomRepository;
        this.subjectRepository = subjectRepository;
        this.invigilatorRepository = invigilatorRepository;
        this.hardConstraintValidator = hardConstraintValidator;
        this.subjectClusteringService = subjectClusteringService;
        this.bottleneckAnalysisService = bottleneckAnalysisService;
        this.jobs = new SolverJobCoordinator(roomRepository, subjectRepository);
        this.storedComparison = StoredScheduleComparison.using(examScheduleRepository);
    }

    public ScheduleOptimizationService(ExamScheduleRepository examScheduleRepository,
            ExamSessionRepository examSessionRepository, RoomRepository roomRepository,
            SubjectRepository subjectRepository, InvigilatorRepository invigilatorRepository,
            HardConstraintValidator hardConstraintValidator, SubjectClusteringService subjectClusteringService) {
        this(examScheduleRepository, examSessionRepository, roomRepository, subjectRepository, invigilatorRepository,
                hardConstraintValidator, subjectClusteringService, null);
    }

    private TimeframePolicy timeframePolicy = new TimeframePolicy();

    @Autowired(required = false)
    public void setTimeframePolicy(TimeframePolicy policy) {
        if (policy != null) {
            timeframePolicy = policy;
        }
    }

    void setLocalSolverRestoreGate(LocalSolverRestoreGate gate) { jobs.setLocalSolverRestoreGate(gate); }
    void setSolverJobStore(SolverJobStore store) { jobs.setSolverJobStore(store); }
    public void setSolverJobRepository(SolverJobRepository repository) { jobs.setSolverJobRepository(repository); }
    public void setTransactionTemplate(TransactionTemplate transactions) { jobs.setTransactionTemplate(transactions); }
    public void setEventPublisher(ApplicationEventPublisher events) { jobs.setEventPublisher(events); }
    public void setLecturerBusyTimeRepository(LecturerBusyTimeRepository repository) { lecturerBusyTimeRepository = repository; }
    public void setSoftConstraintEvaluator(SoftConstraintEvaluator evaluator) { softConstraintEvaluator = evaluator; }
    public void setConstraintConfigService(ConstraintConfigService service) { constraintConfigService = service; }
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository repository) { examTimeframeConfigRepository = repository; }
    public void setStudentEnrollmentRepository(StudentEnrollmentRepository repository) { studentEnrollmentRepository = repository; }
    public void setStudentRepository(StudentRepository repository) { studentRepository = repository; }

    /** Discard local projections of the database image replaced by native import. */
    public void evictRestoredDatabaseProjections() {
        requestedSubjectCodesByScheduleId.clear();
        jobs.evictRestoredDatabaseProjections();
    }

    @Override
    public Set<String> getRequestedSubjectCodes(Long scheduleId) {
        if (scheduleId == null) return Collections.emptySet();
        return requestedSubjectCodesByScheduleId.getOrDefault(scheduleId, Collections.emptySet());
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional(rollbackFor = Exception.class)
    public int recoverStaleJobsOnStartup() {
        return jobs.recoverStaleJobs();
    }

    @Override
    public String queueAutoScheduling(ScheduleRequestDTO request) {
        if (examTimeframeConfigRepository != null) {
            examTimeframeConfigRepository.findTopByOrderByIdDesc().ifPresent(config -> {
                var conflicts = timeframePolicy.validateDateRange(request.getStartDate(), request.getEndDate(), config);
                if (!conflicts.isEmpty()) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST.value(), conflicts.getFirst().getDescription());
                }
            });
        }
        boolean v2 = sectionAdapter != null && sectionAdapter.enabled();
        if (sectionAdapter != null && !v2)
            throw new BusinessException(409, "Chế độ lịch lịch sử chỉ để tra cứu. Cần bật chính sách Campus V2 để sinh lịch mới.");
        if (request.getOrganizingFacultyId() != null && !v2)
            throw new BusinessException(409, "Chế độ khoa V2 chưa được kích hoạt.");
        return jobs.queueAutoScheduling(request, this::dispatchSolverWork, this::runHeuristicSolver,
                bottleneckAnalysisService, v2);
    }

    CompletableFuture<Void> dispatchSolverWork(Runnable work) {
        return CompletableFuture.runAsync(work);
    }

    CompletableFuture<Void> getJobFuture(String jobId) { return jobs.getJobFuture(jobId); }

    @Override
    public boolean isTermLocked(String term) { return jobs.isTermLocked(term); }

    @Override
    public AlgorithmResultDTO getJobStatus(String jobId) { return jobs.getJobStatus(jobId); }

    /**
     * ESS-185: Core Heuristic / CSP Solver Engine:
     * 1. Nạp danh sách môn học, phòng thi hoạt động, giảng viên hoạt động & lịch
     * bận từ DB.
     * 2. Sắp xếp ưu tiên môn khó xếp (môn Đại cương nửa đầu, môn LAB/chuyên dụng
     * trước, đông SV trước).
     * 3. Phân bổ (Ngày, Ca 1..4, Phòng đúng room_type, Đủ định mức giám thị hợp lệ không
     * trùng lịch bận/quota).
     * 4. Chấm điểm 9 HC & 5 SC, lưu ExamSchedule (DRAFT) + ExamSession vào DB trong
     * giao dịch ACID.
     */
    @Transactional(rollbackFor = Exception.class)
    public AlgorithmResultDTO runHeuristicSolver(String jobId, ScheduleRequestDTO req) {
        var lease = jobs.acquireDirectJobLease();
        boolean releaseAfterTransaction = false;
        try {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                    throw new IllegalStateException("A solver write transaction requires completion synchronization");
                }
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        lease.close();
                    }
                });
                releaseAfterTransaction = true;
            }
            return runHeuristicSolver(jobId, req, System.nanoTime() + TimeUnit.SECONDS.toNanos(MAX_JOB_SECONDS));
        } finally {
            if (!releaseAfterTransaction) lease.close();
        }
    }

    private AlgorithmResultDTO runHeuristicSolver(String jobId, ScheduleRequestDTO req, long deadline) {
        requireJobBudget(deadline);
        int mcq = ExamStaffingPolicy.normalizeMcqProctors(req.getMcqProctors());
        if (mcq == 2 && (sectionAdapter == null || !sectionAdapter.enabled()))
            throw new BusinessException(409, "Chế độ trắc nghiệm 2 giám thị yêu cầu chính sách Campus.");
        if (sectionAdapter != null) {
            if (!sectionAdapter.enabled()) throw new BusinessException(409, "Cần bật chính sách Campus V2 để sinh lịch mới.");
            return sectionAdapter.solve(jobId, req, deadline);
        }
        if (req.getOrganizingFacultyId() != null) throw new BusinessException(409, "Chế độ khoa V2 chưa được kích hoạt.");
        List<Subject> allSubjects = subjectRepository != null ? subjectRepository.findAll() : Collections.emptyList();
        // Admission already checked, but the worker uses a new catalog snapshot. Do not silently
        // narrow the user's explicitly requested scope if the catalog changed after admission.
        List<Long> missing = missingRequestedSubjects(req.getSubjectIds(), allSubjects);
        if (!missing.isEmpty()) {
            return infeasibleInput(jobId, "MISSING_REQUESTED_SUBJECTS", missingSubjectsDiagnostic(missing),
                    (int) missing.stream().distinct().count());
        }
        List<Subject> subjects = (req.getSubjectIds() != null && !req.getSubjectIds().isEmpty())
                ? allSubjects.stream().filter(s -> req.getSubjectIds().contains(s.getId())).toList()
                : allSubjects;
        var hc07Requirements = hardConstraintValidator.resolveHc07Requirements(subjects);
        List<Conflict> missingStaffingData = new ArrayList<>();
        for (Subject subject : subjects) {
            if (!com.ess.common.util.ExamDurationPolicy.allowed(subject.getDefaultDuration())) {
                missingStaffingData.add(Conflict.builder().conflictType("HC09_INVALID_TIME_SLOT")
                        .description("[HC-09] " + subject.getSubjectCode() + ": " + com.ess.common.util.ExamDurationPolicy.ERROR)
                        .isHardConstraint(true).build());
            }
            var requirement = hc07Requirements.getOrDefault(subject, Hc07DepartmentPolicy.NOT_APPLICABLE);
            if (ExamStaffingPolicy.hasUnspecifiedFormat(subject)) {
                missingStaffingData.add(HardConstraintValidator.unspecifiedExamFormat(subject, null));
            }
            if (requirement.unresolved()) {
                missingStaffingData.add(HardConstraintValidator.missingHc07Data(subject, null, requirement));
            }
        }
        if (!missingStaffingData.isEmpty()) {
            return AlgorithmResultDTO.builder()
                    .jobId(jobId).status("INFEASIBLE").fitnessScore(0.0).hardViolations(missingStaffingData.size())
                    .softPenalties(0.0).remainingConflicts(missingStaffingData).build();
        }
        List<Room> activeRooms = roomRepository != null
                ? roomRepository.findAll().stream()
                        .filter(Room::isActive)
                        .filter(r -> req.getAvailableRoomIds() == null || req.getAvailableRoomIds().isEmpty()
                                || req.getAvailableRoomIds().contains(r.getId()))
                        .sorted(Comparator.comparingInt(Room::getCapacity).reversed())
                        .toList()
                : Collections.emptyList();
        List<Invigilator> activeInvigilators = invigilatorRepository != null
                ? invigilatorRepository.findAll().stream()
                        .filter(Invigilator::isActive)
                        .toList()
                : Collections.emptyList();
        int maxRoomStaffing = subjects.stream().mapToInt(ExamStaffingPolicy::requiredProctors).max().orElse(0);
        List<BusyTimeDTO> busyTimes = loadBusyTimes();

        if (subjects.isEmpty() || activeRooms.isEmpty()) {
            boolean noSubjects = subjects.isEmpty();
            return infeasibleInput(jobId, noSubjects ? "NO_SUBJECTS" : "NO_ACTIVE_ROOMS",
                    noSubjects ? "Không có môn thi để sinh lịch."
                            : "Không có phòng thi hoạt động trong phạm vi đã chọn.", 1);
        }

        Set<LocalDate> excludedDates = new HashSet<>();
        List<Integer> enabledSlots = new ArrayList<>(List.of(1, 2, 3, 4));
        Map<Integer, Integer> slotDurations = new HashMap<>();
        Optional<ExamTimeframeConfig> timeframe = examTimeframeConfigRepository == null ? Optional.empty()
                : examTimeframeConfigRepository.findTopByOrderByIdDesc();
        ExamScoringCalendar scoringCalendar = ExamScoringCalendar.from(timeframe.orElse(null));
        if (timeframe.isPresent()) {
            timeframe.ifPresent(tf -> {
                if (tf.getExcludedDates() != null) {
                    excludedDates.addAll(tf.getExcludedDates());
                }
                if (tf.getSlots() != null && !tf.getSlots().isEmpty()) {
                    List<Integer> activeSlotNums = tf.getSlots().stream()
                            .filter(ExamSlotConfig::isEnabled)
                            .map(ExamSlotConfig::getSlotNumber)
                            .sorted()
                            .toList();
                    // An explicitly configured but disabled slot set must not re-enable legacy slots.
                    enabledSlots.clear();
                    enabledSlots.addAll(activeSlotNums);
                    for (ExamSlotConfig sc : tf.getSlots()) {
                        if (sc.getDurationMinutes() > 0) {
                            slotDurations.put(sc.getSlotNumber(), sc.getDurationMinutes());
                        }
                    }
                }
            });
        }

        LocalDate configuredStart = timeframe.map(ExamTimeframeConfig::getStartDate).orElse(null);
        LocalDate configuredEnd = timeframe.map(ExamTimeframeConfig::getEndDate).orElse(null);
        List<LocalDate> admissibleDates = buildDateRange(req.getStartDate(), req.getEndDate()).stream()
                .filter(d -> configuredStart == null || !d.isBefore(configuredStart))
                .filter(d -> configuredEnd == null || !d.isAfter(configuredEnd))
                .toList();
        if (admissibleDates.isEmpty()) {
            return infeasibleInput(jobId, "TIMEFRAME_OUT_OF_RANGE",
                    "[HC-09] Khoảng ngày yêu cầu không giao với khung thời gian thi đã cấu hình.", 1);
        }
        List<LocalDate> availableDates = admissibleDates.stream().filter(d -> !excludedDates.contains(d)).toList();
        if (availableDates.isEmpty()) {
            return infeasibleInput(jobId, "TIMEFRAME_EXCLUDED_DATE",
                    "[HC-09] Không còn ngày thi sau khi loại trừ các ngày nghỉ đã cấu hình.", 1);
        }
        if (enabledSlots.isEmpty()) {
            return infeasibleInput(jobId, "TIMEFRAME_SLOT_DISABLED",
                    "[HC-09] Không có ca thi được bật trong khung thời gian đã cấu hình.", 1);
        }
        if (timeframe.isPresent()) {
            var firstAvailableDate = availableDates.getFirst();
            enabledSlots.removeIf(slot -> timeframePolicy.validateSlot(firstAvailableDate, slot, timeframe.get())
                    .stream().anyMatch(c -> TimeframePolicy.TYPE_BUFFER_INSUFFICIENT.equals(c.getConflictType())));
            if (enabledSlots.isEmpty()) {
                return infeasibleInput(jobId, TimeframePolicy.TYPE_BUFFER_INSUFFICIENT,
                        "[HC-09] Không còn ca thi có thời lượng và thời gian đệm hợp lệ.", 1);
            }
        }

        Map<String, List<Student>> enrolledBySubject = loadEnrolledStudentsBySubject(subjects, req.getAcademicTerm());

        int targetSolutions = req.getSolutionCount() != null ? Math.max(1, req.getSolutionCount()) : 1;
        int popSize = req.getPopulationSize() != null ? Math.max(1, Math.min(req.getPopulationSize(), 100)) : 20;
        int maxGenerations = req.getMaxGenerations() != null ? Math.max(1, Math.min(req.getMaxGenerations(), 200)) : 50;
        int maxEvaluationsPerOption = Math.min(popSize * maxGenerations, subjects.size() > 30 ? 12 : 40);
        Map<String, Integer> preloadedSoftWeights = constraintConfigService != null
                ? constraintConfigService.getSoftWeightsMap()
                : Collections.emptyMap();

        // ESS-185: preserve V30's cluster and explicit week preferences, without excluding
        // a legal fallback date when the preferred window cannot satisfy the hard constraints.
        Map<String, List<Subject>> clusters = subjectClusteringService == null ? Map.of()
                : subjectClusteringService.clusterSubjects(subjects);
        Set<Long> generalClusterIds = clusters.getOrDefault(SubjectClusteringService.CLUSTER_GENERAL, List.of())
                .stream().map(Subject::getId).filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, List<LocalDate>> clusterWindows = subjectClusteringService == null ? Map.of()
                : subjectClusteringService.allocateTimeWindows(req.getStartDate(), req.getEndDate(),
                        scoringCalendar.excludedDates());
        List<LocalDate> generalSubjectDates = preferredDatesFirst(availableDates,
                new HashSet<>(clusterWindows.getOrDefault(SubjectClusteringService.CLUSTER_GENERAL, List.of())));
        List<LocalDate> majorSubjectDates = preferredDatesFirst(availableDates,
                new HashSet<>(clusterWindows.getOrDefault(SubjectClusteringService.CLUSTER_MAJOR, List.of())));

        Map<Integer, Set<LocalDate>> eligibleDatesByWeek = new HashMap<>();
        ExamScoringCalendar.eligibleWeeks(req.getStartDate(), req.getEndDate(), scoringCalendar.excludedDates())
                .forEach((date, week) -> eligibleDatesByWeek.computeIfAbsent(week, ignored -> new HashSet<>()).add(date));
        Map<Integer, List<LocalDate>> orderedDatesByTargetWeek = new HashMap<>();
        subjects.stream().map(Subject::getTargetWeek).filter(Objects::nonNull).distinct()
                .forEach(week -> orderedDatesByTargetWeek.put(week,
                        preferredDatesFirst(availableDates, eligibleDatesByWeek.getOrDefault(week, Set.of()))));

        List<Subject> baseOrderedSubjects = new ArrayList<>(subjects);
        baseOrderedSubjects.sort(Comparator
                .comparing((Subject s) -> s.getTargetWeek() != null ? s.getTargetWeek()
                        : (isGeneralClusterSubject(s, generalClusterIds) ? 1 : 2))
                .thenComparingInt(s -> switch (ExamRoomPolicy.roomNeed(s)) {
                    case DRAWING, CONFLICTING -> 0;
                    case LAB, PRACTICAL_LAB, COMPUTER_ROOM -> 1;
                    case SPECIAL -> 2;
                    case ANY -> 3;
                })
                .thenComparing(Comparator.comparingInt(Subject::getExpectedStudents).reversed()));

        Set<String> busySet = new HashSet<>();
        for (BusyTimeDTO b : busyTimes) {
            if (b.getTeacherId() != null && b.getBusyDate() != null) {
                busySet.add(b.getTeacherId() + "_" + b.getBusyDate() + "_Slot" + b.getBusySlot());
            }
        }

        Set<String> requestedCodes = new HashSet<>();
        for (Subject s : subjects) {
            if (s.getSubjectCode() != null && !s.getSubjectCode().isBlank()) {
                requestedCodes.add(s.getSubjectCode().trim().toUpperCase(Locale.ROOT));
            }
        }
        AlgorithmResultDTO bestResult = null;
        ExamSchedule bestInfeasibleDraft = null;
        List<ExamSession> bestInfeasibleSessions = null;
        double bestInfeasibleFitness = -Double.MAX_VALUE;
        List<Long> generatedScheduleIds = new ArrayList<>();
        long solveStartMs = System.currentTimeMillis();

        for (int solIdx = 0; solIdx < targetSolutions; solIdx++) {
            Random rng = new Random(31L * (solIdx + 1) + 7L * popSize + maxGenerations);
            List<Subject> bestOrder = new ArrayList<>(baseOrderedSubjects);
            if (solIdx > 0 && bestOrder.size() > 1) {
                Collections.rotate(bestOrder, solIdx % bestOrder.size());
            }
            List<Integer> bestSlotOrder = new ArrayList<>(enabledSlots);
            if (solIdx > 0 && bestSlotOrder.size() > 1) {
                Collections.rotate(bestSlotOrder, solIdx % bestSlotOrder.size());
            }

            ExamSchedule bestDraft = null;
            List<ExamSession> bestSessions = null;
            List<Conflict> bestConflicts = Collections.emptyList();
            int bestHardViolations = Integer.MAX_VALUE;
            double bestFitness = -1.0;
            double bestSoftPenalty = Double.MAX_VALUE;

            int evaluations = 0;
            long optionDeadlineMs = System.currentTimeMillis() + 2500L;
            for (int gen = 0; gen < maxGenerations && evaluations < maxEvaluationsPerOption
                    && System.currentTimeMillis() < optionDeadlineMs; gen++) {
                List<Subject> eliteOrder = new ArrayList<>(bestOrder);
                List<Integer> eliteSlots = new ArrayList<>(bestSlotOrder);
                for (int ind = 0; ind < popSize && evaluations < maxEvaluationsPerOption
                        && System.currentTimeMillis() < optionDeadlineMs; ind++) {
                    requireJobBudget(deadline);
                    evaluations++;
                    List<Subject> candidateOrder = new ArrayList<>(eliteOrder);
                    List<Integer> candidateSlots = new ArrayList<>(eliteSlots);
                    if (evaluations > 1) {
                        if (candidateOrder.size() > 1) {
                            int i1 = rng.nextInt(candidateOrder.size());
                            int i2 = rng.nextInt(candidateOrder.size());
                            Collections.swap(candidateOrder, i1, i2);
                        }
                        if (candidateSlots.size() > 1 && ind % 2 == 1) {
                            Collections.rotate(candidateSlots, 1 + (ind % (candidateSlots.size() - 1)));
                        }
                    }

                    ExamSchedule draftSchedule = ExamSchedule.builder()
                            .academicTerm(req.getAcademicTerm())
                            .status("DRAFT")
                            .fitnessScore(100.0)
                            .isLocked(false)
                            .startDate(req.getStartDate())
                            .endDate(req.getEndDate())
                            .build();

                    List<ExamSession> generatedSessions = new ArrayList<>();
                    Set<String> usedRoomSlots = new HashSet<>();
                    Set<String> usedInvigilatorSlots = new HashSet<>();
                    Set<String> usedStudentSlots = new HashSet<>();
                    Map<Long, Integer> invigilatorDutyCounts = new HashMap<>();

                    int unplacedSubjects = 0;
                    List<Conflict> resourceShortages = new ArrayList<>();
                    List<Conflict> unplacedDiagnostics = new ArrayList<>();
                    if (activeInvigilators.size() < maxRoomStaffing) {
                        int missingInv = maxRoomStaffing - activeInvigilators.size();
                        resourceShortages.add(Conflict.builder()
                                .conflictType("HC04_INVIGILATOR_COUNT")
                                .description("[HC-04] Thiếu " + missingInv
                                        + " giám thị hoạt động (môn cần nhiều nhất yêu cầu " + maxRoomStaffing
                                        + " giám thị/phòng, hiện chỉ có " + activeInvigilators.size() + ").")
                                .isHardConstraint(true)
                                .build());
                    }
                    for (Subject subject : candidateOrder) {
                        int requiredProctors = ExamStaffingPolicy.requiredProctors(subject);
                        var roomNeed = ExamRoomPolicy.roomNeed(subject);
                        List<Room> matchingRooms = activeRooms.stream()
                                .filter(r -> ExamRoomPolicy.roomMatches(roomNeed, r))
                                .toList();
                        if (matchingRooms.isEmpty()) {
                            unplacedSubjects++;
                            unplacedDiagnostics.add(Conflict.builder()
                                    .conflictType("NO_MATCHING_ROOM")
                                    .description(switch (roomNeed) {
                                        case DRAWING -> "[HC-08] Không có phòng vẽ (DRAWING) cho môn " + subject.getSubjectCode();
                                        case CONFLICTING -> "[HC-08] Môn " + subject.getSubjectCode()
                                                + " có yêu cầu phòng lịch sử hoặc mâu thuẫn quy tắc campus; cần cập nhật trước khi sinh lịch.";
                                        default -> "Không có phòng thi phù hợp cho môn " + subject.getSubjectCode();
                                    })
                                    .isHardConstraint(true)
                                    .build());
                            continue;
                        }

                        String subjKey = subject.getSubjectCode() != null
                                ? subject.getSubjectCode().trim().toUpperCase(Locale.ROOT)
                                : "";
                        List<Student> subjectStudents = enrolledBySubject.getOrDefault(subjKey,
                                Collections.emptyList());
                        int requiredStudents = !subjectStudents.isEmpty() ? subjectStudents.size()
                                : Math.max(0, subject.getExpectedStudents());
                        int totalMatchingCapacity = matchingRooms.stream().mapToInt(Room::getCapacity).sum();
                        // SRS §4.3: only fall back to consecutive shifts if the compatible LAB pool
                        // cannot seat the complete eligible roster in a single shift.
                        boolean requiresLabSplit = (roomNeed == ExamRoomPolicy.RoomNeed.LAB || roomNeed == ExamRoomPolicy.RoomNeed.PRACTICAL_LAB)
                                && requiredStudents > totalMatchingCapacity && !subjectStudents.isEmpty();
                        if (requiredStudents > totalMatchingCapacity && !requiresLabSplit) {
                            int deficit = requiredStudents - totalMatchingCapacity;
                            String headcount = subjectStudents.isEmpty() ? " SV dự kiến" : " SV đủ điều kiện";
                            unplacedSubjects++;
                            unplacedDiagnostics.add(Conflict.builder()
                                    .conflictType("ROOM_CAPACITY_SHORTAGE")
                                    .description("Thiếu " + deficit + " chỗ cho môn " + subject.getSubjectCode()
                                            + " (" + requiredStudents + headcount + " / tổng sức chứa "
                                            + totalMatchingCapacity + " chỗ).")
                                    .isHardConstraint(true)
                                    .build());
                            continue;
                        }

                        int catalogDuration = subject.getDefaultDuration();
                        // An enabled slot reserves time; it does not set the subject's exam length.
                        boolean hasValidCatalogDuration = com.ess.common.util.ExamDurationPolicy.allowed(catalogDuration);
                        List<Integer> compatibleSlots = hasValidCatalogDuration
                                ? candidateSlots.stream()
                                        .filter(slot -> slotDurations.getOrDefault(slot, catalogDuration) >= catalogDuration)
                                        .toList()
                                : candidateSlots;
                        if (compatibleSlots.isEmpty() && !candidateSlots.isEmpty()) {
                            unplacedSubjects++;
                            unplacedDiagnostics.add(Conflict.builder()
                                    .conflictType("HC09_INVALID_TIME_SLOT")
                                    .description("[HC-09] Không có ca thi đủ " + catalogDuration
                                            + " phút cho môn " + subject.getSubjectCode() + ".")
                                    .isHardConstraint(true)
                                    .build());
                            continue;
                        }

                        boolean placed = false;
                        List<LocalDate> subjectDates = subject.getTargetWeek() != null
                                ? orderedDatesByTargetWeek.getOrDefault(subject.getTargetWeek(), availableDates)
                                : (isGeneralClusterSubject(subject, generalClusterIds) ? generalSubjectDates : majorSubjectDates);
                        var requirement = hc07Requirements.getOrDefault(subject, Hc07DepartmentPolicy.NOT_APPLICABLE);
                        if (requiresLabSplit) {
                            var batch = planLabSplit(draftSchedule, subject, subjectStudents, subjectDates,
                                    compatibleSlots, timeframe.orElse(null), matchingRooms, activeInvigilators,
                                    requirement, generatedSessions, usedRoomSlots, usedInvigilatorSlots,
                                    invigilatorDutyCounts, busySet, deadline);
                            if (batch.isEmpty()) {
                                unplacedSubjects++;
                                unplacedDiagnostics.add(Conflict.builder()
                                        .conflictType("LAB_SPLIT_INFEASIBLE")
                                        .description("[HC-08] Không tìm được chuỗi ca phòng máy liên tiếp trong cùng ngày "
                                                + "đủ chỗ và đủ giám thị cho toàn bộ môn " + subject.getSubjectCode() + ".")
                                        .isHardConstraint(true)
                                        .build());
                            } else {
                                commitPlacementBatch(batch, generatedSessions, usedRoomSlots, usedInvigilatorSlots,
                                        usedStudentSlots, invigilatorDutyCounts);
                            }
                            continue;
                        }
                        outer: for (LocalDate date : subjectDates) {
                            for (int slot : compatibleSlots) {
                                // Lọc các phòng còn trống ngay trong (date, slot) rồi mới chọn tổ hợp đủ chỗ
                                // (cho phép xếp song song nhiều môn cùng ca)
                                List<Room> freeRoomsInSlot = matchingRooms.stream()
                                        .filter(r -> !usedRoomSlots
                                                .contains(roomSlotKey(date, slot, r.getId())))
                                        .toList();
                                if (freeRoomsInSlot.isEmpty()) {
                                    continue;
                                }
                                List<Room> allocatedRooms = selectRoomsForStudents(freeRoomsInSlot,
                                        Math.max(1, requiredStudents));
                                int freeSlotCapacity = allocatedRooms.stream().mapToInt(Room::getCapacity).sum();
                                if (requiredStudents > freeSlotCapacity) {
                                    continue;
                                }
                                boolean studentConflict = subjectStudents.stream()
                                        .anyMatch(st -> usedStudentSlots
                                                .contains(st.getStudentCode() + "_" + date + "_Slot" + slot));
                                if (studentConflict) {
                                    continue;
                                }

                                List<List<Invigilator>> essayTeams = null;
                                if (allocatedRooms.size() > 1 && requirement.rule()
                                        == Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS) {
                                    List<Invigilator> sameSlotCandidates = eligibleInvigilators(
                                            activeInvigilators, date, slot, usedInvigilatorSlots, List.of(),
                                            invigilatorDutyCounts, busySet, requirement).stream()
                                            .filter(invigilator -> SubjectPolicy.matchesResponsibleFaculty(subject, invigilator))
                                            .toList();
                                    essayTeams = pickEssayRoomTeams(subject, requirement, sameSlotCandidates,
                                            allocatedRooms.size(), () -> requireJobBudget(deadline));
                                    if (essayTeams.isEmpty()) continue;
                                }

                                List<ExamSession> batch = new ArrayList<>();
                                List<Long> batchInvIds = new ArrayList<>();
                                boolean invOk = true;
                                int stuCursor = 0;

                                for (Room room : allocatedRooms) {
                                    List<Invigilator> picked = essayTeams == null ? pickInvigilators(
                                            subject, activeInvigilators, date, slot,
                                            usedInvigilatorSlots, batchInvIds, invigilatorDutyCounts, busySet,
                                            requirement) : essayTeams.get(batch.size());
                                    if (picked.size() != requiredProctors) {
                                        invOk = false;
                                        break;
                                    }
                                    for (Invigilator inv : picked) {
                                        batchInvIds.add(inv.getId());
                                    }
                                    int duration = hasValidCatalogDuration ? catalogDuration
                                            : slotDurations.getOrDefault(slot, catalogDuration > 0 ? catalogDuration : 90);
                                    int take = Math.min(Math.max(1, room.getCapacity()),
                                            subjectStudents.size() - stuCursor);
                                    batch.add(buildSession(draftSchedule, subject, room, date, slot, duration, picked,
                                            subjectStudents.subList(stuCursor, stuCursor + take)));
                                    stuCursor += take;
                                }

                                if (invOk) {
                                    commitPlacementBatch(batch, generatedSessions, usedRoomSlots, usedInvigilatorSlots,
                                            usedStudentSlots, invigilatorDutyCounts);
                                    placed = true;
                                    break outer;
                                }
                            }
                        }
                        if (!placed) {
                            unplacedSubjects++;
                        }
                    }

                    List<Conflict> conflicts = new ArrayList<>(hardConstraintValidator.validateAll9HardConstraints(
                            generatedSessions, busyTimes, true));
                    conflicts.addAll(resourceShortages);
                    // A shortage diagnosing an unplaced subject is not a second hard violation.
                    int totalHard = conflicts.size() + unplacedSubjects;
                    conflicts.addAll(unplacedDiagnostics);
                    double softPenalty = 0.0;
                    double fitness;
                    if (softConstraintEvaluator != null) {
                        SoftPenaltyReportDTO report = softConstraintEvaluator.evaluate(generatedSessions,
                                preloadedSoftWeights, activeInvigilators, scoringCalendar);
                        softPenalty = report.getTotalPenalty();
                        fitness = Math.max(0.0, report.getFitnessScore() - totalHard * 15.0);
                    } else {
                        fitness = fitnessWithHardViolations(totalHard);
                    }

                    boolean isBetter = bestDraft == null
                            || totalHard < bestHardViolations
                            || (totalHard == bestHardViolations && fitness > bestFitness);
                    if (isBetter) {
                        bestDraft = draftSchedule;
                        bestSessions = generatedSessions;
                        bestConflicts = conflicts;
                        bestHardViolations = totalHard;
                        bestFitness = fitness;
                        bestSoftPenalty = softPenalty;
                        bestOrder = candidateOrder;
                        bestSlotOrder = candidateSlots;
                    }
                    if (totalHard == 0 && bestFitness >= 99.99) {
                        break;
                    }
                }
                if (bestHardViolations == 0 && bestFitness >= 99.99) {
                    break;
                }
            }

            log.info(
                    "[Solver] Phương án #{}/{}: đã đánh giá {} cá thể (popSize={}, maxGen={}), fitness={}, hardViolations={}",
                    solIdx + 1, targetSolutions, evaluations, popSize, maxGenerations, bestFitness,
                    bestHardViolations);
            int progressPercent = 40 + (int) Math.round(((solIdx + 1) * 50.0) / Math.max(1, targetSolutions));
            jobs.emitProgress(
                    jobId,
                    progressPercent,
                    "Tối ưu hóa phương án lịch thi #" + (solIdx + 1) + "/" + targetSolutions,
                    solveStartMs,
                    Math.max(2L, (targetSolutions - solIdx - 1) * 5L),
                    "PROCESSING",
                    null
            );

            boolean feasible = bestHardViolations == 0;
            Long savedScheduleId = null;
            String serializedScope = requestedCodes.isEmpty() ? null : String.join(",", requestedCodes);
            if (feasible) {
                savedScheduleId = SolverDraftPersistence.save(examScheduleRepository, bestDraft, "DRAFT",
                        bestFitness, serializedScope, bestSessions);
                if (savedScheduleId != null) {
                    generatedScheduleIds.add(savedScheduleId);
                }
                if (savedScheduleId != null && !requestedCodes.isEmpty()) {
                    requestedSubjectCodesByScheduleId.put(savedScheduleId,
                            Collections.unmodifiableSet(new HashSet<>(requestedCodes)));
                }
            } else if (bestResult == null
                    || (!"PROCESSING".equals(bestResult.getStatus()) && bestFitness > bestInfeasibleFitness)) {
                bestInfeasibleDraft = bestDraft;
                bestInfeasibleSessions = bestSessions;
                bestInfeasibleFitness = bestFitness;
            }

            String solStatus = feasible ? "PROCESSING" : "INFEASIBLE";
            AlgorithmResultDTO candidate = AlgorithmResultDTO.builder()
                    .jobId(jobId)
                    .scheduleId(savedScheduleId)
                    .scheduleIds(generatedScheduleIds.isEmpty() ? null : List.copyOf(generatedScheduleIds))
                    .status(solStatus)
                    .fitnessScore(bestFitness)
                    .hardViolations(bestHardViolations)
                    .softPenalties(bestSoftPenalty)
                    .remainingConflicts(bestConflicts)
                    .build();

            boolean bestIsFeasible = bestResult != null && "PROCESSING".equals(bestResult.getStatus());
            if (bestResult == null
                    || (feasible && !bestIsFeasible)
                    || (feasible == bestIsFeasible && candidate.getFitnessScore() > bestResult.getFitnessScore())) {
                bestResult = candidate;
            }
        }
        if (bestResult != null && !"PROCESSING".equals(bestResult.getStatus()) && bestInfeasibleDraft != null) {
            Long savedInfeasibleId = SolverDraftPersistence.save(examScheduleRepository, bestInfeasibleDraft,
                    "INFEASIBLE", bestInfeasibleFitness, requestedCodes.isEmpty() ? null : String.join(",", requestedCodes),
                    bestInfeasibleSessions);
            bestResult.setScheduleId(savedInfeasibleId);
            if (savedInfeasibleId != null && !requestedCodes.isEmpty()) {
                requestedSubjectCodesByScheduleId.put(savedInfeasibleId,
                        Collections.unmodifiableSet(new HashSet<>(requestedCodes)));
            }
        }
        if (bestResult != null && !generatedScheduleIds.isEmpty()) {
            bestResult.setScheduleIds(List.copyOf(generatedScheduleIds));
        }
        return bestResult;
    }

    private static AlgorithmResultDTO infeasibleInput(String jobId, String code, String explanation, int count) {
        var conflict = Conflict.builder().conflictType(code).description(explanation).isHardConstraint(true).build();
        return AlgorithmResultDTO.builder()
                .jobId(jobId).status("INFEASIBLE").fitnessScore(0.0).hardViolations(count).softPenalties(0.0)
                .remainingConflicts(List.of(conflict)).build();
    }

    private Map<String, List<Student>> loadEnrolledStudentsBySubject(List<Subject> subjects, String academicTerm) {
        Map<String, List<Student>> result = new HashMap<>();
        if (subjects == null || subjects.isEmpty() || studentEnrollmentRepository == null) {
            return result;
        }
        String targetTerm = academicTerm != null ? academicTerm.trim() : "";
        Set<String> requestedSubjectCodes = new HashSet<>();
        for (Subject s : subjects) {
            if (s.getSubjectCode() != null) {
                requestedSubjectCodes.add(s.getSubjectCode().trim().toUpperCase(Locale.ROOT));
            }
        }
        Map<String, Student> studentByCode = new HashMap<>();
        if (studentRepository != null) {
            for (Student st : studentRepository.findAll()) {
                if (st.getStudentCode() != null) {
                    studentByCode.put(st.getStudentCode().trim(), st);
                }
            }
        }
        Map<String, Set<String>> seenPerSubject = new HashMap<>();
        for (StudentEnrollment en : studentEnrollmentRepository.findAll()) {
            if (en.getSubjectCode() == null || en.getStudentCode() == null)
                continue;
            if (!Boolean.TRUE.equals(en.getIsEligible()))
                continue;
            String enTerm = en.getSemesterId() != null ? en.getSemesterId().trim() : "";
            if (!targetTerm.isEmpty() && !enTerm.equalsIgnoreCase(targetTerm)) {
                continue;
            }
            String normSubj = en.getSubjectCode().trim().toUpperCase(Locale.ROOT);
            if (!requestedSubjectCodes.contains(normSubj))
                continue;
            String stuCode = en.getStudentCode().trim();
            if (!seenPerSubject.computeIfAbsent(normSubj, k -> new HashSet<>()).add(stuCode)) {
                continue;
            }
            Student st = studentByCode.get(stuCode);
            if (st == null) {
                st = Student.builder()
                        .studentCode(stuCode)
                        .fullName("SV " + stuCode)
                        .className(en.getCourseClassCode())
                        .faculty(en.getSubjectFaculty())
                        .build();
            }
            result.computeIfAbsent(normSubj, k -> new ArrayList<>()).add(st);
        }
        return result;
    }

    private static boolean isGeneralClusterSubject(Subject subject, Set<Long> generalClusterIds) {
        return subject.isGeneral() || (subject.getId() != null && generalClusterIds.contains(subject.getId()));
    }

    private static List<LocalDate> preferredDatesFirst(List<LocalDate> availableDates, Set<LocalDate> preferredDates) {
        if (preferredDates.isEmpty()) {
            return availableDates;
        }
        return availableDates.stream()
                .sorted(Comparator.comparing((LocalDate date) -> !preferredDates.contains(date))
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    private List<LocalDate> buildDateRange(LocalDate start, LocalDate end) {
        List<LocalDate> dates = new ArrayList<>();
        LocalDate cur = start;
        while (!cur.isAfter(end)) {
            dates.add(cur);
            cur = cur.plusDays(1);
        }
        return dates;
    }

    private List<ExamSession> planLabSplit(ExamSchedule draft, Subject subject, List<Student> students,
            List<LocalDate> dates, List<Integer> compatibleSlots, ExamTimeframeConfig timeframe,
            List<Room> matchingRooms, List<Invigilator> invigilators, Hc07DepartmentPolicy.Requirement requirement,
            List<ExamSession> priorSessions, Set<String> usedRoomSlots, Set<String> usedInvigilatorSlots,
            Map<Long, Integer> duties, Set<String> busy, long deadline) {
        if (timeframe == null || timeframe.getSlots() == null) return List.of();
        Set<String> roster = new HashSet<>();
        for (Student student : students) {
            if (student.getStudentCode() == null || student.getStudentCode().isBlank()
                    || !roster.add(student.getStudentCode().strip().toUpperCase(Locale.ROOT))) {
                return List.of();
            }
        }
        var usableSlots = timeframe.getSlots().stream()
                .filter(Objects::nonNull).filter(ExamSlotConfig::isEnabled)
                .filter(slot -> compatibleSlots.contains(slot.getSlotNumber()) && slot.getStartTime() != null
                        && slot.getSlotNumber() >= 1 && slot.getSlotNumber() <= 4
                        && slot.getDurationMinutes() > 0 && slot.getBufferMinutes() >= 15 && slot.getBufferMinutes() <= 30)
                .sorted(Comparator.comparingInt(ExamSlotConfig::getSlotNumber)).toList();
        Set<String> occupiedStudents = new HashSet<>();
        for (ExamSession prior : priorSessions) {
            for (StudentRegistration registration : prior.getRegistrations()) {
                if (registration.getMssv() != null) {
                    occupiedStudents.add(splitStudentSlotKey(registration.getMssv(), prior.getExamDate(), prior.getTimeSlot()));
                }
            }
        }

        for (LocalDate date : dates) {
            requireJobBudget(deadline);
            for (int length = 2; length <= usableSlots.size() && length <= 4; length++) {
                for (int begin = 0; begin + length <= usableSlots.size(); begin++) {
                    List<ExamSlotConfig> window = usableSlots.subList(begin, begin + length);
                    if (!isConsecutiveLabWindow(date, window, timeframe, subject.getDefaultDuration())) continue;
                    Map<Integer, ExamSlotConfig> slotConfigs = new HashMap<>();
                    List<LabSplitPlanner.AvailableSlot> options = new ArrayList<>();
                    for (ExamSlotConfig slot : window) {
                        slotConfigs.put(slot.getSlotNumber(), slot);
                        options.add(new LabSplitPlanner.AvailableSlot(slot.getSlotNumber(), matchingRooms.stream()
                                .filter(r -> r.getCapacity() > 0 && !usedRoomSlots.contains(roomSlotKey(date, slot.getSlotNumber(), r.getId())))
                                .toList()));
                    }
                    if (options.stream().anyMatch(slot -> slot.rooms().isEmpty())) continue;
                    var plan = LabSplitPlanner.plan(options, students, ExamStaffingPolicy.requiredProctors(subject),
                            (student, slot) -> !occupiedStudents.contains(splitStudentSlotKey(student.getStudentCode(), date, slot)),
                            (slot, picked, provisionalDuties) -> eligibleInvigilators(invigilators, date, slot,
                                    usedInvigilatorSlots, picked, provisionalDuties, busy, requirement).stream()
                                    .filter(invigilator -> SubjectPolicy.matchesResponsibleFaculty(subject, invigilator))
                                    .toList(),
                            (first, second) -> compatiblePair(subject, requirement, first, second),
                            duties, () -> requireJobBudget(deadline));
                    if (!plan.isEmpty()) {
                        return plan.stream().map(part -> buildSession(draft, subject, part.room(), date, part.slot(),
                                subject.getDefaultDuration() >= 15 ? subject.getDefaultDuration()
                                        : slotConfigs.get(part.slot()).getDurationMinutes(),
                                part.invigilators(), part.students())).toList();
                    }
                }
            }
        }
        return List.of();
    }

    private boolean isConsecutiveLabWindow(LocalDate date, List<ExamSlotConfig> window,
            ExamTimeframeConfig timeframe, int catalogDuration) {
        ExamSlotConfig previous = null;
        LocalDateTime earliestNextStart = null;
        for (ExamSlotConfig slot : window) {
            LocalDateTime start = date.atTime(slot.getStartTime());
            LocalDateTime finish = start.plusMinutes(slot.getDurationMinutes());
            if (finish.isAfter(date.plusDays(1).atStartOfDay())
                    || !timeframePolicy.validateSlot(date, slot.getSlotNumber(), timeframe, null, catalogDuration).isEmpty()
                    || (previous != null && (slot.getSlotNumber() != previous.getSlotNumber() + 1
                            || start.isBefore(earliestNextStart)))) {
                return false;
            }
            previous = slot;
            earliestNextStart = finish.plusMinutes(slot.getBufferMinutes());
        }
        return true;
    }

    private static String splitStudentSlotKey(String studentCode, LocalDate date, int slot) {
        return studentCode.strip().toUpperCase(Locale.ROOT) + "_" + date + "_Slot" + slot;
    }

    private static ExamSession buildSession(ExamSchedule draft, Subject subject, Room room, LocalDate date,
            int slot, int duration, List<Invigilator> picked, List<Student> students) {
        ExamSession session = ExamSession.builder()
                .examSchedule(draft)
                .subject(subject)
                .room(room)
                .examDate(date)
                .timeSlot(slot)
                .durationMinutes(duration)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>(picked))
                .registrations(new ArrayList<>())
                .build();
        for (Student student : students) {
            session.getRegistrations().add(StudentRegistration.builder()
                    .examSession(session)
                    .mssv(student.getStudentCode())
                    .fullName(student.getFullName())
                    .dateOfBirth(student.getDateOfBirth())
                    .classGroup(student.getClassName() != null ? student.getClassName() : "N/A")
                    .major(student.getFaculty())
                    .faculty(student.getFaculty())
                    .build());
        }
        return session;
    }

    private static String roomSlotKey(LocalDate date, int slot, Long roomId) {
        return date + "_Slot" + slot + "_Room_" + roomId;
    }

    private static void commitPlacementBatch(List<ExamSession> batch, List<ExamSession> generatedSessions,
            Set<String> usedRoomSlots, Set<String> usedInvigilatorSlots, Set<String> usedStudentSlots,
            Map<Long, Integer> invigilatorDutyCounts) {
        for (ExamSession session : batch) {
            String slotKey = session.getExamDate() + "_Slot" + session.getTimeSlot();
            usedRoomSlots.add(roomSlotKey(session.getExamDate(), session.getTimeSlot(), session.getRoom().getId()));
            for (Invigilator invigilator : session.getInvigilators()) {
                usedInvigilatorSlots.add(slotKey + "_Inv_" + invigilator.getId());
                invigilatorDutyCounts.merge(invigilator.getId(), 1, Integer::sum);
            }
            for (StudentRegistration registration : session.getRegistrations()) {
                usedStudentSlots.add(registration.getMssv() + "_" + slotKey);
            }
            generatedSessions.add(session);
        }
    }

    private List<Room> selectRoomsForStudents(List<Room> candidates, int studentCount) {
        List<Room> chosen = new ArrayList<>();
        int covered = 0;
        for (Room r : candidates) {
            chosen.add(r);
            covered += Math.max(1, r.getCapacity());
            if (covered >= studentCount) {
                break;
            }
        }
        return chosen;
    }

    List<Invigilator> pickInvigilators(
            Subject subject,
            List<Invigilator> pool,
            LocalDate date,
            int slot,
            Set<String> usedInvSlots,
            List<Long> batchUsedIds,
            Map<Long, Integer> dutyCounts,
            Set<String> busySet) {
        var requirement = hardConstraintValidator.resolveHc07Requirements(
                subject == null ? List.of() : List.of(subject))
                .getOrDefault(subject, Hc07DepartmentPolicy.NOT_APPLICABLE);
        return pickInvigilators(subject, pool, date, slot, usedInvSlots, batchUsedIds, dutyCounts, busySet, requirement);
    }

    private List<Invigilator> pickInvigilators(
            Subject subject,
            List<Invigilator> pool,
            LocalDate date,
            int slot,
            Set<String> usedInvSlots,
            List<Long> batchUsedIds,
            Map<Long, Integer> dutyCounts,
            Set<String> busySet,
            Hc07DepartmentPolicy.Requirement requirement) {
        if (ExamStaffingPolicy.hasUnspecifiedFormat(subject)) return List.of();
        List<Invigilator> eligible = eligibleInvigilators(pool, date, slot, usedInvSlots, batchUsedIds,
                dutyCounts, busySet, requirement);

        if (ExamStaffingPolicy.requiredProctors(subject) == 1) {
            return eligible.stream()
                    .filter(invigilator -> SubjectPolicy.matchesResponsibleFaculty(subject, invigilator))
                    .limit(1).toList();
        }
        if (eligible.size() < ExamStaffingPolicy.DEFAULT_PROCTORS) {
            return List.of();
        }
        // HC-06 and HC-07 apply to the projected pair, even if each candidate is eligible.
        for (int i = 0; i < eligible.size(); i++) {
            for (int j = i + 1; j < eligible.size(); j++) {
                if (compatiblePair(subject, requirement, eligible.get(i), eligible.get(j))) {
                    return List.of(eligible.get(i), eligible.get(j));
                }
            }
        }
        return List.of();
    }

    /**
     * Selects all disjoint same-slot essay teams before committing any rooms. Taking
     * the first valid pair alone may strand two members of the same department.
     */
    static List<List<Invigilator>> pickEssayRoomTeams(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            List<Invigilator> eligibleByDuty, int rooms, Runnable checkDeadline) {
        var byId = new LinkedHashMap<Long, Invigilator>();
        for (Invigilator invigilator : eligibleByDuty) {
            if (invigilator.getId() != null && requirement.matches(invigilator)
                    && SubjectPolicy.matchesResponsibleFaculty(subject, invigilator)) {
                byId.putIfAbsent(invigilator.getId(), invigilator);
            }
        }
        var candidates = new ArrayList<>(byId.values());
        int count = candidates.size();
        if (requirement.availableProctors(candidates) < 2 * rooms) return List.of();

        // Preserve the original least-duty pair order in the common case. If that
        // local choice strands the next room, find a matching using the full graph.
        var matching = new int[count];
        Arrays.fill(matching, -1);
        var teams = new ArrayList<List<Invigilator>>(rooms);
        for (int i = 0; i < count; i++) {
            checkDeadline.run();
            if (matching[i] >= 0) continue;
            for (int j = i + 1; j < count; j++) {
                if ((j & 63) == 0) checkDeadline.run();
                if (matching[j] < 0 && compatiblePair(subject, requirement, candidates.get(i), candidates.get(j))) {
                    matching[i] = j;
                    matching[j] = i;
                    teams.add(List.of(candidates.get(i), candidates.get(j)));
                    if (teams.size() == rooms) return List.copyOf(teams);
                    break;
                }
            }
        }

        int[] exact = ProctorPairMatching.complete(count, rooms,
                (i, j) -> compatiblePair(subject, requirement, candidates.get(i), candidates.get(j)), checkDeadline);
        if (exact.length == 0) return List.of();
        teams.clear();
        for (int i = 0; i < exact.length; i++) {
            if (exact[i] > i) teams.add(List.of(candidates.get(i), candidates.get(exact[i])));
        }
        return List.copyOf(teams);
    }

    private static List<Invigilator> eligibleInvigilators(List<Invigilator> pool, LocalDate date, int slot,
            Set<String> usedInvSlots, List<Long> batchUsedIds, Map<Long, Integer> dutyCounts, Set<String> busySet,
            Hc07DepartmentPolicy.Requirement requirement) {
        return pool.stream()
                .filter(requirement::matches)
                .filter(inv -> inv.getId() != null)
                .filter(inv -> !batchUsedIds.contains(inv.getId()))
                .filter(inv -> !usedInvSlots.contains(date + "_Slot" + slot + "_Inv_" + inv.getId()))
                .filter(inv -> !busySet.contains(inv.getId() + "_" + date + "_Slot" + slot))
                .filter(inv -> inv.getMaxDutySlots() <= 0
                        || dutyCounts.getOrDefault(inv.getId(), 0) < inv.getMaxDutySlots())
                .sorted(Comparator.comparingInt(inv -> dutyCounts.getOrDefault(inv.getId(), 0)))
                .toList();
    }

    private static boolean compatiblePair(Subject subject, Hc07DepartmentPolicy.Requirement requirement,
            Invigilator first, Invigilator second) {
        return !Objects.equals(first.getId(), second.getId())
                && requirement.matchesPair(first, second)
                && SubjectPolicy.matchesPairFaculty(subject, first, second);
    }

    private List<BusyTimeDTO> loadBusyTimes() {
        return ExamBusyTimeSnapshot.read(lecturerBusyTimeRepository);
    }
    /** Legacy in-process saved-score comparison, with its original pair result and tie handling. */
    public Map<String, Object> compareSchedules(Long scheduleId1, Long scheduleId2) {
        return storedComparison.compareStoredFitness(scheduleId1, scheduleId2);
    }

    public Map<String, Object> compareSolutions(Long scheduleId1, Long scheduleId2) {
        return compareSchedules(scheduleId1, scheduleId2);
    }

    public double computeFitnessScore(List<ExamSession> sessions, List<Conflict> conflicts) {
        return fitnessWithHardViolations(conflicts != null ? conflicts.size() : 0);
    }

    private static double fitnessWithHardViolations(int count) {
        return Math.max(0.0, 1000.0 - count * 100.0);
    }
}
