package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.schedule.dto.ScheduleComparisonDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO.DisplayMetric;
import com.ess.modules.schedule.dto.SelectOfficialResultDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.service.SoftConstraintEvaluator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.service.StudentScheduleCache;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;

import java.util.*;

@Service
public class ScheduleComparisonServiceImpl implements ScheduleComparisonService, StoredScheduleComparison {

    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.schedule.proposal.CoProposalLifecycleHook coProposalLifecycle;
    private final LifecycleSuccessAuditWriter auditWriter;
    private final StoredScheduleComparison storedFitness;
    private SoftConstraintEvaluator softConstraintEvaluator;
    private ConstraintConfigService constraintConfigService;
    private InvigilatorRepository invigilatorRepository;
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private StudentScheduleCache studentScheduleCache;

    @Autowired(required = false)
    public void setStudentScheduleCache(StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    private void evictStudentScheduleCacheAfterCommit() {
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }
    }

    public ScheduleComparisonServiceImpl(
            ExamScheduleRepository examScheduleRepository,
            ExamSessionRepository examSessionRepository,
            LifecycleSuccessAuditWriter auditWriter) {
        this.examScheduleRepository = examScheduleRepository;
        this.examSessionRepository = examSessionRepository;
        this.auditWriter = auditWriter;
        this.storedFitness = StoredScheduleComparison.using(examScheduleRepository);
    }

    @Autowired(required = false)
    public void setSoftConstraintEvaluator(SoftConstraintEvaluator softConstraintEvaluator) {
        this.softConstraintEvaluator = softConstraintEvaluator;
    }

    @Autowired(required = false)
    public void setConstraintConfigService(ConstraintConfigService constraintConfigService) {
        this.constraintConfigService = constraintConfigService;
    }

    @Autowired(required = false)
    void setSoftScoringContextSources(InvigilatorRepository invigilatorRepository,
                                      ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.invigilatorRepository = invigilatorRepository;
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }

    private record SoftScoringInputs(Map<String, Integer> weights, List<Invigilator> eligibleRoster,
                                     ExamScoringCalendar calendar) {}

    private SoftScoringInputs readCurrentSoftScoringInputs() {
        if (softConstraintEvaluator == null) return null;
        Map<String, Integer> weights = constraintConfigService != null
                ? constraintConfigService.getSoftWeightsMap() : Collections.emptyMap();
        if (invigilatorRepository == null || examTimeframeConfigRepository == null) {
            return new SoftScoringInputs(weights, null, null);
        }
        var roster = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        var calendar = ExamScoringCalendar.from(examTimeframeConfigRepository.findTopByOrderByIdDesc().orElse(null));
        return new SoftScoringInputs(weights, roster, calendar);
    }

    @Override
    public Map<String, Object> compareStoredFitness(Long first, Long second) {
        return storedFitness.compareStoredFitness(first, second);
    }

    @Override
    @Transactional(readOnly = true)
    public ScheduleComparisonDTO compareSchedules(List<Long> scheduleIds) {
        List<Long> distinctIds = scheduleIds == null
                ? List.of()
                : scheduleIds.stream().filter(Objects::nonNull).distinct().toList();

        if (distinctIds.size() < 2 || distinctIds.size() > 3) {
            throw new BusinessException("Vui lòng chọn từ 2 đến 3 phương án lịch thi khác nhau để so sánh.");
        }

        SoftScoringInputs scoringInputs = readCurrentSoftScoringInputs();
        List<ScheduleMetricItemDTO> items = new ArrayList<>();
        for (Long id : distinctIds) {
            ExamSchedule schedule = examScheduleRepository.findById(id)
                    .orElseThrow(
                            () -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + id));
            List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(id);
            items.add(computeMetrics(schedule, sessions, scoringInputs));
        }

        Long bestFitnessId = items.stream()
                .max(Comparator.comparingDouble(ScheduleMetricItemDTO::getFitnessScore))
                .map(ScheduleMetricItemDTO::getScheduleId)
                .orElse(null);

        Long lowestSoftId = items.stream()
                .min(Comparator.comparingInt(ScheduleMetricItemDTO::getSoftViolationCount))
                .map(ScheduleMetricItemDTO::getScheduleId)
                .orElse(null);

        Long bestUtilId = items.stream()
                .max(Comparator.comparingDouble(ScheduleMetricItemDTO::getAverageRoomUtilization))
                .map(ScheduleMetricItemDTO::getScheduleId)
                .orElse(null);

        Long fewestDaysId = items.stream()
                .min(Comparator.comparingInt(ScheduleMetricItemDTO::getTotalExamDays))
                .map(ScheduleMetricItemDTO::getScheduleId)
                .orElse(null);

        Long recommendedId = items.stream()
                // Diagnostic and archived rows stay visible for comparison, but are not choices.
                .filter(item -> !isInfeasible(item.getStatus()) && !"ARCHIVED".equalsIgnoreCase(item.getStatus()))
                .max(Comparator
                        .comparingDouble(ScheduleMetricItemDTO::getFitnessScore)
                        .thenComparing(Comparator.comparingInt(ScheduleMetricItemDTO::getSoftViolationCount).reversed())
                        .thenComparingDouble(ScheduleMetricItemDTO::getAverageRoomUtilization)
                        .thenComparing(Comparator.comparingInt(ScheduleMetricItemDTO::getTotalExamDays).reversed()))
                .map(ScheduleMetricItemDTO::getScheduleId)
                .orElse(null);

        return ScheduleComparisonDTO.builder()
                .items(items)
                .recommendedScheduleId(recommendedId)
                .bestFitnessScheduleId(bestFitnessId)
                .lowestSoftViolationScheduleId(lowestSoftId)
                .bestUtilizationScheduleId(bestUtilId)
                .fewestDaysScheduleId(fewestDaysId)
                .build();
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ, rollbackFor = Exception.class)
    public SelectOfficialResultDTO selectOfficialSchedule(Long scheduleId) {
        if (coProposalLifecycle != null) coProposalLifecycle.lockBeforeReads();
        if (sectionMutation!=null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        requireOfficialSelectionIsolation();
        // InnoDB holds the PK records and gaps through commit. This must precede
        // all term/sibling reads so a new row cannot enter after the last check.
        // Publication also acquires schedule records in ascending primary-key order.
        var keys = examScheduleRepository.lockOfficialSelectionTermKeyspace();
        var initialTarget = keys.stream().filter(key -> scheduleId.equals(key.getId())).findFirst();
        String term = initialTarget.map(key -> normalizedTerm(key.getAcademicTerm())).orElse(null);
        var lockIds = new TreeSet<>(examScheduleRepository.findOfficialSelectionTermIds(scheduleId));
        lockIds.add(scheduleId);
        if (term != null) {
            keys.stream()
                    .filter(key -> belongsToNormalizedTerm(term, key.getAcademicTerm()))
                    .map(ExamScheduleRepository.PublicationTermKey::getId)
                    .forEach(lockIds::add);
        }
        Map<Long, ExamScheduleRepository.PublicationState> snapshots = new HashMap<>();
        for (Long id : lockIds) {
            examScheduleRepository.lockPublicationState(id).ifPresent(row -> snapshots.put(id, row));
        }

        var selected = snapshots.get(scheduleId);
        if (selected == null) {
            throw new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + scheduleId);
        }
        if ("ARCHIVED".equalsIgnoreCase(selected.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể chọn phương án đã lưu trữ làm phương án chính thức.");
        }
        if (isInfeasible(selected.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể chọn phương án chưa khả thi (INFEASIBLE) làm phương án chính thức.");
        }
        var currentTermIds = examScheduleRepository.findOfficialSelectionTermIds(scheduleId);
        // SQL equality drives archival, but a normalized alias may only appear in the publication keys.
        boolean unlockedNormalizedSibling = term != null && examScheduleRepository.lockOfficialSelectionTermKeyspace().stream()
                .anyMatch(key -> belongsToNormalizedTerm(term, key.getAcademicTerm())
                        && !snapshots.containsKey(key.getId()));
        if (initialTarget.isEmpty()
                || !Objects.equals(initialTarget.get().getAcademicTerm(), selected.getAcademicTerm())
                || !snapshots.keySet().containsAll(currentTermIds)
                || unlockedNormalizedSibling) {
            // Do not acquire newly discovered locks after the first ordered pass.
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Danh sách phương án của học kỳ đã thay đổi. Vui lòng tải lại trước khi chọn.");
        }

        // The locking projection, not a stale managed entity, decides whether a sibling is protected.
        var protectedSibling = lockIds.stream()
                .filter(id -> !scheduleId.equals(id))
                .map(snapshots::get)
                .filter(Objects::nonNull)
                .filter(row -> belongsToNormalizedTerm(term, row.getAcademicTerm())
                        || currentTermIds.contains(row.getId()))
                .filter(ScheduleComparisonServiceImpl::isProtectedPeerStatus)
                .findFirst();
        if (protectedSibling.isPresent()) {
            var sibling = protectedSibling.get();
            if ("PUBLISHED".equalsIgnoreCase(sibling.getStatus())) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Học kỳ đã có lịch thi #" + sibling.getId()
                                + " được công bố. Không thể chọn phương án khác làm lịch chính thức.");
            }
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể chọn phương án #" + scheduleId + " khi phương án #" + sibling.getId()
                            + " đang ở trạng thái " + sibling.getStatus()
                            + ". Vui lòng trả về nháp hoặc mở khóa phương án đó trước.");
        }

        // Use the same locked projection and iteration order as the original archival loop.
        // Check all affected policies before the first lifecycle/archive write.
        List<Long> idsToArchive = currentTermIds.stream()
                .filter(id -> !scheduleId.equals(id) && "DRAFT".equalsIgnoreCase(snapshots.get(id).getStatus())
                        && !isLocked(snapshots.get(id))).toList();
        if (sectionMutation != null) {
            ExamSchedule selectedSchedule = examScheduleRepository.findById(scheduleId)
                    .orElseThrow(() -> new BusinessException(409,"Phương án đã thay đổi."));
            // Unknown versions must not become official or archive alternatives.
            ExamStaffingPolicy.mcqProctorsForSchedule(selectedSchedule);
            if (!"PUBLISHED".equalsIgnoreCase(selected.getStatus())
                    && selectedSchedule.getPolicyVersion() < 2) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Phương án lịch cũ cần sinh lại theo chính sách Campus trước khi chọn.");
            }
            for (Long id : idsToArchive) {
                ExamSchedule sibling = examScheduleRepository.findById(id)
                        .orElseThrow(() -> new BusinessException(409,"Phương án đã thay đổi."));
                ExamStaffingPolicy.mcqProctorsForSchedule(sibling);
            }
            if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(selectedSchedule)) {
                if (!sectionMutation.enabled()) throw new BusinessException(409,"Chưa kích hoạt guard chọn V2.");
                sectionMutation.verifyCandidate(selectedSchedule,examSessionRepository.findByExamScheduleId(scheduleId),true);
            }
        }
        List<Long> archivedIds = new ArrayList<>();
        for (Long id : idsToArchive) {
            if (coProposalLifecycle != null) coProposalLifecycle.beforeCloseLockedDraft(id, "ARCHIVED");
            if (examScheduleRepository.archiveByOfficialSelection(id) != 1) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Trạng thái phương án đã thay đổi. Vui lòng tải lại trước khi chọn.");
            }
            archivedIds.add(id);
        }
        if (!archivedIds.isEmpty()) {
            Map<String, Object> afterState = new LinkedHashMap<>();
            afterState.put("officialScheduleId", scheduleId);
            afterState.put("academicTerm", selected.getAcademicTerm());
            afterState.put("status", selected.getStatus());
            afterState.put("archivedScheduleIds", List.copyOf(archivedIds));
            auditWriter.recordDiff("SELECT_OFFICIAL_SCHEDULE", "ExamSchedule#" + scheduleId, null, afterState);
        }
        evictStudentScheduleCacheAfterCommit();

        return SelectOfficialResultDTO.builder()
                .officialScheduleId(scheduleId)
                .academicTerm(selected.getAcademicTerm())
                .status(selected.getStatus())
                .official(true)
                .archivedScheduleIds(archivedIds)
                .build();
    }

    private static boolean isLocked(ExamScheduleRepository.PublicationState candidate) {
        Number locked = candidate.getLockedFlag();
        return locked != null && locked.intValue() != 0;
    }

    private static boolean isProtectedPeerStatus(ExamScheduleRepository.PublicationState candidate) {
        String status = candidate.getStatus();
        return isLocked(candidate)
                || "PENDING_APPROVAL".equalsIgnoreCase(status)
                || "PENDING".equalsIgnoreCase(status)
                || "APPROVED".equalsIgnoreCase(status)
                || "PUBLISHED".equalsIgnoreCase(status);
    }

    private static void requireOfficialSelectionIsolation() {
        // Spring REQUIRED joins the caller's transaction without upgrading it.
        // Refuse lower/unspecified caller isolation instead of silently losing gap locks.
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (!Objects.equals(isolation, Connection.TRANSACTION_REPEATABLE_READ)
                && !Objects.equals(isolation, Connection.TRANSACTION_SERIALIZABLE)) {
            throw new IllegalTransactionStateException(
                    "Official schedule selection requires an explicit repeatable-read or serializable transaction");
        }
    }

    private static boolean belongsToNormalizedTerm(String term, String candidateTerm) {
        return term != null && term.equalsIgnoreCase(normalizedTerm(candidateTerm));
    }

    private static String normalizedTerm(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ScheduleMetricItemDTO computeMetrics(ExamSchedule schedule, List<ExamSession> sessions,
                                                SoftScoringInputs scoringInputs) {
        int consecutiveExams = countStudentConsecutiveExams(sessions);
        double invigilatorDeviation = computeInvigilatorLoadDeviation(sessions);
        double avgUtilization = computeAverageUtilization(sessions);
        int examDays = (int) sessions.stream()
                .map(ExamSession::getExamDate)
                .filter(Objects::nonNull)
                .distinct()
                .count();
        int softViolations = computeSoftViolationScore(sessions, consecutiveExams, invigilatorDeviation, scoringInputs);
        boolean official = isOfficialSchedule(schedule);

        return ScheduleMetricItemDTO.builder()
                .scheduleId(schedule.getId())
                .academicTerm(schedule.getAcademicTerm())
                .status(schedule.getStatus())
                .official(official)
                .fitnessScore(round1(schedule.getFitnessScore()))
                .softViolationCount(softViolations)
                .studentConsecutiveExams(consecutiveExams)
                .invigilatorLoadDeviation(round2(invigilatorDeviation))
                .averageRoomUtilization(round1(avgUtilization))
                .totalExamDays(examDays)
                .totalSessions(sessions.size())
                .policyVersion(schedule.getPolicyVersion())
                .mcqProctors(ExamStaffingPolicy.isSupportedPolicyVersion(schedule.getPolicyVersion())
                        ? ExamStaffingPolicy.mcqProctorsForSchedule(schedule) : null)
                .unavailableDisplayMetrics(unavailableDisplayMetrics(schedule, sessions, examDays))
                .build();
    }

    // Only comparison display reads these flags. Stored scores and recommendations are unchanged.
    private static Set<DisplayMetric> unavailableDisplayMetrics(ExamSchedule schedule, List<ExamSession> sessions,
                                                                 int examDays) {
        var unavailable = EnumSet.noneOf(DisplayMetric.class);
        if (!Double.isFinite(schedule.getFitnessScore())) unavailable.add(DisplayMetric.FITNESS);
        if (sessions.isEmpty()) unavailable.add(DisplayMetric.SOFT_VIOLATIONS);
        if (sessions.stream().noneMatch(s -> s.getExamDate() != null && s.getRegistrations() != null
                && s.getRegistrations().stream().anyMatch(r -> r != null && r.getMssv() != null && !r.getMssv().isBlank()))) {
            unavailable.add(DisplayMetric.CONSECUTIVE_EXAMS);
        }
        if (sessions.stream().noneMatch(s -> s.getInvigilators() != null
                && s.getInvigilators().stream().anyMatch(i -> i != null && i.getId() != null))) {
            unavailable.add(DisplayMetric.INVIGILATOR_DEVIATION);
        }
        if (sessions.stream().noneMatch(s -> s.getRoom() != null && s.getRoom().getCapacity() > 0)) {
            unavailable.add(DisplayMetric.ROOM_UTILIZATION);
        }
        if (examDays == 0) unavailable.add(DisplayMetric.EXAM_DAYS);
        return Set.copyOf(unavailable);
    }

    private int computeSoftViolationScore(List<ExamSession> sessions, int consecutiveExams,
                                          double invigilatorDeviation, SoftScoringInputs inputs) {
        if (inputs != null) {
            SoftPenaltyReportDTO report = inputs.calendar() == null
                    ? softConstraintEvaluator.evaluate(sessions, inputs.weights())
                    : softConstraintEvaluator.evaluate(sessions, inputs.weights(), inputs.eligibleRoster(), inputs.calendar());
            if (report != null) {
                return (int) Math.round(report.getTotalPenalty());
            }
        }
        return consecutiveExams + (int) Math.round(invigilatorDeviation);
    }

    private static boolean isInfeasible(String status) {
        return status != null && "INFEASIBLE".equalsIgnoreCase(status.trim());
    }

    private boolean isOfficialSchedule(ExamSchedule schedule) {
        if (schedule == null || "ARCHIVED".equalsIgnoreCase(schedule.getStatus())
                || isInfeasible(schedule.getStatus())) {
            return false;
        }
        String status = schedule.getStatus() == null ? "" : schedule.getStatus().trim().toUpperCase(Locale.ROOT);
        if ("PENDING_APPROVAL".equals(status) || "APPROVED".equals(status) || "PUBLISHED".equals(status)) {
            return true;
        }
        if (schedule.getAcademicTerm() == null || schedule.getAcademicTerm().isBlank()) {
            return false;
        }
        List<ExamSchedule> termSchedules = examScheduleRepository.findAllByAcademicTerm(schedule.getAcademicTerm());
        if (termSchedules == null || termSchedules.size() < 2) {
            return false;
        }
        long activeCount = termSchedules.stream()
                .filter(s -> !"ARCHIVED".equalsIgnoreCase(s.getStatus()) && !isInfeasible(s.getStatus()))
                .count();
        return activeCount == 1;
    }

    private int countStudentConsecutiveExams(List<ExamSession> sessions) {
        Map<String, List<Integer>> slotsByStudentDate = new HashMap<>();
        for (ExamSession session : sessions) {
            if (session.getExamDate() == null || session.getRegistrations() == null)
                continue;
            for (StudentRegistration reg : session.getRegistrations()) {
                if (reg.getMssv() == null || reg.getMssv().isBlank())
                    continue;
                String key = reg.getMssv().trim() + "|" + session.getExamDate();
                slotsByStudentDate.computeIfAbsent(key, k -> new ArrayList<>()).add(session.getTimeSlot());
            }
        }
        int consecutive = 0;
        for (List<Integer> slots : slotsByStudentDate.values()) {
            Collections.sort(slots);
            for (int i = 1; i < slots.size(); i++) {
                if (slots.get(i) - slots.get(i - 1) == 1) {
                    consecutive++;
                }
            }
        }
        return consecutive;
    }

    private double computeInvigilatorLoadDeviation(List<ExamSession> sessions) {
        Map<Long, Integer> countByInvigilator = new HashMap<>();
        for (ExamSession session : sessions) {
            if (session.getInvigilators() == null)
                continue;
            for (Invigilator invigilator : session.getInvigilators()) {
                if (invigilator != null && invigilator.getId() != null) {
                    countByInvigilator.merge(invigilator.getId(), 1, Integer::sum);
                }
            }
        }
        if (countByInvigilator.size() <= 1) {
            return 0.0;
        }
        double mean = countByInvigilator.values().stream().mapToInt(Integer::intValue).average().orElse(0.0);
        double variance = countByInvigilator.values().stream()
                .mapToDouble(c -> Math.pow(c - mean, 2))
                .average()
                .orElse(0.0);
        return Math.sqrt(variance);
    }

    private double computeAverageUtilization(List<ExamSession> sessions) {
        double sum = 0.0;
        int validCount = 0;
        for (ExamSession session : sessions) {
            if (session.getRoom() == null || session.getRoom().getCapacity() <= 0)
                continue;
            int students = session.getRegistrations() == null ? 0 : session.getRegistrations().size();
            sum += (students * 100.0) / session.getRoom().getCapacity();
            validCount++;
        }
        return validCount == 0 ? 0.0 : sum / validCount;
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}
