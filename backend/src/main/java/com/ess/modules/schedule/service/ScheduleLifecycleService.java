package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.schedule.dto.UnlockRequestItemDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.optimizer.SolverDraftScope;
import com.ess.modules.solver.optimizer.SectionScheduleGuard;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.service.StudentScheduleCache;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * ESS-48 (ESS-213) & ESS-63 (ESS-217):
 * - State Machine vòng đời lịch thi: DRAFT -> PENDING_APPROVAL -> APPROVED ->
 * PUBLISHED (khóa cứng isLocked = true).
 * - Quy trình Yêu cầu mở khóa lịch thi khẩn cấp (CBKT gửi lý do, Admin duyệt/từ
 * chối + ghi Audit Log).
 */
@Service
public class ScheduleLifecycleService {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING = "PENDING_APPROVAL";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_PUBLISHED = "PUBLISHED";

    private final ExamScheduleRepository examScheduleRepository;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.schedule.proposal.CoProposalLifecycleHook coProposalLifecycle;

    private final LifecycleSuccessAuditWriter auditWriter;
    private final ScheduleUnlockWorkflow unlocks;
    private final SchedulePublicationChecks publicationChecks;

    private PublicationNotificationOutbox emailNotificationService;
    private ExamScheduleSlotSnapshotRepository slotSnapshotRepository;

    @Autowired(required = false)
    public void setSlotSnapshotRepository(ExamScheduleSlotSnapshotRepository slotSnapshotRepository) {
        this.slotSnapshotRepository = slotSnapshotRepository;
    }

    private ExamSessionRepository examSessionRepository;
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private HardConstraintValidator hardConstraintValidator;
    private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private SolverJobRepository solverJobRepository;
    private SeatingRollCallService seatingRollCallService;
    private StudentEnrollmentRepository studentEnrollmentRepository;
    private SolverDraftScope solverDraftScope;
    private StudentScheduleCache studentScheduleCache;

    @Autowired
    public ScheduleLifecycleService(ExamScheduleRepository schedules, ScheduleUnlockRequestRepository requests,
            LifecycleSuccessAuditWriter auditWriter, SchedulePublicationChecks checks, ExamSessionRepository sessions,
            PublicationNotificationOutbox outbox, SeatingRollCallService seating, StudentScheduleCache studentCache) {
        this.examScheduleRepository = Objects.requireNonNull(schedules);
        this.auditWriter = Objects.requireNonNull(auditWriter);
        this.unlocks = new ScheduleUnlockWorkflow(schedules, Objects.requireNonNull(requests), auditWriter);
        this.publicationChecks = Objects.requireNonNull(checks);
        this.examSessionRepository = Objects.requireNonNull(sessions);
        this.emailNotificationService = Objects.requireNonNull(outbox);
        this.seatingRollCallService = Objects.requireNonNull(seating);
        this.studentScheduleCache = Objects.requireNonNull(studentCache);
    }

    /** Explicit fixtures can supply only the sources relevant to a single lifecycle test. */
    public ScheduleLifecycleService(ExamScheduleRepository schedules, ScheduleUnlockRequestRepository requests,
            LifecycleSuccessAuditWriter auditWriter) {
        this.examScheduleRepository = schedules;
        this.auditWriter = auditWriter;
        this.unlocks = new ScheduleUnlockWorkflow(schedules, requests, auditWriter);
        this.publicationChecks = null;
    }

    private SchedulePublicationChecks getPublicationChecks() {
        return publicationChecks != null ? publicationChecks
                : new SchedulePublicationChecks(examSessionRepository, examTimeframeConfigRepository,
                        hardConstraintValidator, lecturerBusyTimeRepository, solverJobRepository,
                        studentEnrollmentRepository, solverDraftScope);
    }

    @Autowired(required = false)
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }


    public void setStudentScheduleCache(StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    private void invalidateStudentScheduleCache() {
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }
    }

    public void setScheduleOptimizationService(SolverDraftScope solverDraftScope) {
        this.solverDraftScope = solverDraftScope;
    }

    public void setStudentEnrollmentRepository(StudentEnrollmentRepository studentEnrollmentRepository) {
        this.studentEnrollmentRepository = studentEnrollmentRepository;
    }

    public void setHardConstraintValidator(HardConstraintValidator hardConstraintValidator) {
        this.hardConstraintValidator = hardConstraintValidator;
    }

    public void setLecturerBusyTimeRepository(LecturerBusyTimeRepository lecturerBusyTimeRepository) {
        this.lecturerBusyTimeRepository = lecturerBusyTimeRepository;
    }

    public void setSolverJobRepository(SolverJobRepository solverJobRepository) {
        this.solverJobRepository = solverJobRepository;
    }

    public void setSeatingRollCallService(SeatingRollCallService seatingRollCallService) {
        this.seatingRollCallService = seatingRollCallService;
    }

    public void setExamSessionRepository(ExamSessionRepository examSessionRepository) {
        this.examSessionRepository = examSessionRepository;
    }

    public void setEmailNotificationService(PublicationNotificationOutbox emailNotificationService) {
        this.emailNotificationService = emailNotificationService;
    }

    @Transactional(rollbackFor = Exception.class)
    public ExamSchedule submitForApproval(Long scheduleId, String actor) {
        if (coProposalLifecycle != null) coProposalLifecycle.lockBeforeReads();
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        // Khóa bi quan (SELECT ... FOR UPDATE) trên ExamSchedule để tuần tự hóa các yêu
        // cầu mở khóa đồng thời (ESS-63)
        ExamSchedule schedule = examScheduleRepository.findByIdForUpdate(scheduleId)
                .or(() -> examScheduleRepository.findById(scheduleId))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        ScheduleStateTransitions.requireDraftForSubmission(schedule);
        validateForReview(schedule);
        String before = "{\"status\":\"" + schedule.getStatus() + "\",\"isLocked\":" + schedule.isLocked() + "}";
        if (coProposalLifecycle != null) coProposalLifecycle.beforeCloseLockedDraft(scheduleId, "PENDING_APPROVAL");
        ScheduleStateTransitions.submit(schedule);
        ExamSchedule saved = examScheduleRepository.save(schedule);
        invalidateStudentScheduleCache();
        auditWriter.record("SUBMIT_APPROVAL", "ExamSchedule#" + scheduleId, before,
                "{\"status\":\"" + STATUS_PENDING + "\",\"actor\":\"" + actor + "\"}");
        return saved;
    }

    @Transactional(rollbackFor = Exception.class)
    public ExamSchedule approveSchedule(Long scheduleId, String adminUsername) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        // Khóa bi quan (SELECT ... FOR UPDATE) trên ExamSchedule để tuần tự hóa các yêu
        // cầu mở khóa đồng thời (ESS-63)
        ExamSchedule schedule = examScheduleRepository.findByIdForUpdate(scheduleId)
                .or(() -> examScheduleRepository.findById(scheduleId))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        ScheduleStateTransitions.requirePendingForApproval(schedule);
        // Data may have changed since submission. Recheck while holding the schedule lock.
        validateForReview(schedule);
        String before = "{\"status\":\"" + schedule.getStatus() + "\"}";
        ScheduleStateTransitions.approve(schedule, adminUsername);
        ExamSchedule saved = examScheduleRepository.save(schedule);
        captureSlotSnapshot(saved, true);
        invalidateStudentScheduleCache();
        auditWriter.record("APPROVE_SCHEDULE", "ExamSchedule#" + scheduleId, before,
                "{\"status\":\"" + STATUS_APPROVED + "\",\"approvedBy\":\"" + adminUsername + "\"}");
        return saved;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, rollbackFor = Exception.class)
    public ExamSchedule publishSchedule(Long scheduleId, String adminUsername) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        requirePublicationIsolation();
        ExamSchedule schedule = lockApprovedScheduleForPublication(scheduleId);
        SectionScheduleGuard.requireSupportedPolicy(schedule);
        getPublicationChecks().requirePublishable(scheduleId, schedule);
        // Keep the accepted version's slot snapshot, including published time rendering.
        captureSlotSnapshot(schedule, false);
        // Cấp SBD duy nhất cho mọi thí sinh chưa có SBD TRƯỚC khi khóa cứng lịch thi
        // (ESS-57/48)
        if (seatingRollCallService != null) {
            seatingRollCallService.ensureUniqueSbdsBeforeLock(scheduleId);
        }
        String before = "{\"status\":\"" + schedule.getStatus() + "\",\"isLocked\":" + schedule.isLocked() + "}";
        ScheduleStateTransitions.publish(schedule, adminUsername);
        ExamSchedule saved = examScheduleRepository.save(schedule);

        invalidateStudentScheduleCache();
        if (emailNotificationService != null) {
            emailNotificationService.sendPublicationNotification(scheduleId);
        }
        auditWriter.record("PUBLISH_LOCK_SCHEDULE", "ExamSchedule#" + scheduleId, before,
                "{\"status\":\"" + STATUS_PUBLISHED + "\",\"isLocked\":true,\"publishedBy\":\"" + adminUsername
                        + "\"}");
        return saved;
    }

    private ExamSchedule lockApprovedScheduleForPublication(Long scheduleId) {
        // Share official selection's InnoDB PK record/gap lock before reading term membership.
        // A locking read sees siblings committed after the caller's snapshot; the gaps then
        // keep new siblings out until the status transition and its side effects commit.
        List<ExamScheduleRepository.PublicationTermKey> keys = examScheduleRepository.lockOfficialSelectionTermKeyspace();
        String term = keys.stream()
                .filter(key -> scheduleId.equals(key.getId()))
                .findFirst()
                .map(key -> publicationTerm(key.getAcademicTerm()))
                .orElse(null);

        // The target participates even for old rows without a usable term. Lock peers by ascending
        // primary key before touching any managed schedule to avoid opposite lock orders.
        List<Long> ids = term == null
                ? List.of(scheduleId)
                : keys.stream()
                        .filter(key -> scheduleId.equals(key.getId())
                                || samePublicationTerm(term, publicationTerm(key.getAcademicTerm())))
                        .map(ExamScheduleRepository.PublicationTermKey::getId)
                        .distinct()
                        .sorted()
                        .toList();

        ExamScheduleRepository.PublicationState target = null;
        boolean anotherPublished = false;
        for (Long id : ids) {
            var locked = examScheduleRepository.lockPublicationState(id);
            if (locked.isEmpty()) {
                continue;
            }
            var row = locked.get();
            if (id.equals(scheduleId)) {
                target = row;
            } else if (samePublicationTerm(term, publicationTerm(row.getAcademicTerm()))
                    && STATUS_PUBLISHED.equalsIgnoreCase(row.getStatus())) {
                anotherPublished = true;
            }
        }

        if (target == null) {
            throw new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId);
        }
        if (!STATUS_APPROVED.equalsIgnoreCase(target.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Không thể công bố nhảy cóc! Lịch thi phải ở trạng thái APPROVED. Hiện tại: "
                            + target.getStatus());
        }
        if (!samePublicationTerm(term, publicationTerm(target.getAcademicTerm()))) {
            // Do not acquire more peers out of order if the row changed terms during the wait.
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Học kỳ của lịch thi đã thay đổi. Vui lòng tải lại trước khi công bố.");
        }
        if (anotherPublished) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Học kỳ " + term
                            + " đã có một phương án lịch thi chính thức (PUBLISHED). Vui lòng mở khóa hoặc lưu trữ lịch cũ trước khi công bố lịch mới.");
        }
        // The target's native row lock is still held on this transaction's connection.
        return examScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
    }

    private static void requirePublicationIsolation() {
        // A REQUIRED participant inherits the caller's isolation. Refuse a weaker or
        // unspecified active transaction instead of running a gap scan without gap locks.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
            if (!Objects.equals(isolation, Connection.TRANSACTION_REPEATABLE_READ)
                    && !Objects.equals(isolation, Connection.TRANSACTION_SERIALIZABLE)) {
                throw new IllegalTransactionStateException(
                        "Schedule publication requires an explicit repeatable-read or serializable transaction");
            }
        }
    }

    private static String publicationTerm(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public void validateForReview(ExamSchedule schedule) {
        if (schedule != null) {
            getPublicationChecks().requirePublishable(schedule.getId(), schedule);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public ExamSchedule returnToDraft(Long scheduleId, String reason, String adminUsername) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Vui lòng nhập lý do trả lịch thi về bản nháp.");
        }
        ExamSchedule schedule = examScheduleRepository.findByIdForUpdate(scheduleId)
                .or(() -> examScheduleRepository.findById(scheduleId))
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));

        SectionScheduleGuard.requireSupportedPolicy(schedule);
        if (STATUS_PUBLISHED.equalsIgnoreCase(schedule.getStatus()) || schedule.isLocked()) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Lịch thi đã công bố và khóa cứng. Vui lòng sử dụng quy trình yêu cầu mở khóa khẩn cấp.");
        }
        if (!STATUS_PENDING.equalsIgnoreCase(schedule.getStatus())
                && !"PENDING".equalsIgnoreCase(schedule.getStatus())
                && !STATUS_APPROVED.equalsIgnoreCase(schedule.getStatus())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Chỉ có thể trả về bản nháp cho lịch đang ở trạng thái PENDING_APPROVAL hoặc APPROVED. Hiện tại: "
                            + schedule.getStatus());
        }

        String previousStatus = schedule.getStatus();
        String previousApprover = schedule.getApprovedBy();
        schedule.setStatus(STATUS_DRAFT);
        schedule.setLocked(false);
        schedule.setApprovedBy(null);
        schedule.setApprovedAt(null);
        ExamSchedule saved = examScheduleRepository.save(schedule);
        if (slotSnapshotRepository != null) {
            slotSnapshotRepository.deleteByScheduleId(scheduleId);
        }

        invalidateStudentScheduleCache();
        var after = new java.util.LinkedHashMap<String, Object>();
        after.put("status", STATUS_DRAFT);
        after.put("returnedBy", adminUsername);
        after.put("reason", reason.trim());
        var beforeState = new java.util.LinkedHashMap<String, Object>();
        beforeState.put("status", previousStatus);
        beforeState.put("approvedBy", previousApprover);
        auditWriter.recordDiff("RETURN_TO_DRAFT", "ExamSchedule#" + scheduleId, beforeState, after);
        return saved;
    }

    private void captureSlotSnapshot(ExamSchedule schedule, boolean replaceExisting) {
        if (slotSnapshotRepository == null || schedule == null || schedule.getId() == null) {
            return;
        }
        Long scheduleId = schedule.getId();
        if (!replaceExisting && slotSnapshotRepository.existsByScheduleId(scheduleId)) {
            return;
        }
        Map<Integer, ExamSlotConfig> resolvedSlots = ExamSlotTimeResolver.resolveSlotConfigs(
                null, examTimeframeConfigRepository, schedule);
        if (replaceExisting) {
            slotSnapshotRepository.deleteByScheduleId(scheduleId);
        }
        if (resolvedSlots.isEmpty()) {
            return;
        }
        List<ExamScheduleSlotSnapshot> snapshots = resolvedSlots.values().stream()
                .filter(s -> s != null && s.getStartTime() != null)
                .sorted(java.util.Comparator.comparingInt(ExamSlotConfig::getSlotNumber))
                .map(s -> ExamScheduleSlotSnapshot.builder()
                        .scheduleId(scheduleId)
                        .slotNumber(s.getSlotNumber())
                        .label(s.getLabel() != null ? s.getLabel() : "Ca " + s.getSlotNumber())
                        .startTime(s.getStartTime())
                        .durationMinutes(s.getDurationMinutes() > 0 ? s.getDurationMinutes() : 90)
                        .bufferMinutes(Math.max(0, s.getBufferMinutes()))
                        .enabled(s.isEnabled())
                        .build())
                .toList();
        if (!snapshots.isEmpty()) {
            slotSnapshotRepository.saveAll(snapshots);
        }
    }

    private static boolean samePublicationTerm(String first, String second) {
        return first == null ? second == null : first.equalsIgnoreCase(second);
    }


    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public UnlockRequestItemDTO createUnlockRequest(Long scheduleId, String requestedBy, String reason) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        return unlocks.createUnlockRequest(scheduleId, requestedBy, reason);
    }

    @Transactional(readOnly = true)
    public List<UnlockRequestItemDTO> listUnlockRequests(String status) {
        return unlocks.listUnlockRequests(status);
    }

    @Transactional(rollbackFor = Exception.class)
    public UnlockRequestItemDTO reviewUnlockRequest(Long requestId, String decision, String note, String adminUsername) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        return unlocks.reviewUnlockRequest(requestId, decision, note, adminUsername, this::invalidateStudentScheduleCache);
    }
}
