package com.ess.modules.portal.service;

import com.ess.modules.schedule.service.PublicationNotificationOutbox;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.portal.dto.EmailQueueLogItemDTO;
import com.ess.modules.portal.dto.PublishEmailQueueSummaryDTO;
import com.ess.modules.portal.dto.Reminder24hHistoryItemDTO;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.entity.NotificationDispatchLog;
import com.ess.modules.portal.repository.NotificationDispatchLogRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.student.entity.Subject;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class EmailNotificationService implements PublicationNotificationOutbox {

    public static final int MAX_RETRY_ATTEMPTS = 3;
    public static final int BATCH_SIZE = 50;
    public static final int MAX_SUBJECT_LENGTH = 512;
    public static final int MAX_EXAM_LABEL_LENGTH = 512;
    public static final ZoneId DEFAULT_BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final Duration DEFAULT_PENDING_LEASE_TIMEOUT = Duration.ofMinutes(2);
    public static final String TYPE_PUBLISH = "PUBLISH";
    public static final String TYPE_REMINDER_24H = "REMINDER_24H";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_FAILED = "FAILED";

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DISPLAY_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Duration REMINDER_LEAD_TIME = Duration.ofHours(24);
    private static final Duration REMINDER_CATCHUP_WINDOW = Duration.ofHours(2);

    public record NotificationTask(
            Long scheduleId,
            String toEmail,
            String recipientRole,
            String subject,
            String body
    ) {}

    public record NotificationDispatchRecord(
            Long scheduleId,
            String recipient,
            String recipientRole,
            String subject,
            String status,
            String errorMessage,
            LocalDateTime dispatchedAt
    ) {}

    private record QueuedEmailItem(
            NotificationTask task,
            NotificationDispatchLog existingLog,
            long expectedLeaseVersion
    ) {}

    private record DeliveryOutcome(
            boolean sent,
            int retryCount,
            String errorMessage
    ) {}

    private ExamSessionRepository examSessionRepository;
    private UserRepository userRepository;
    private MailDeliveryClient mailDeliveryClient;
    private NotificationDispatchLogRepository notificationDispatchLogRepository;
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private PlatformTransactionManager transactionManager;

    private volatile long retryBackoffMs = 50L;
    private volatile Duration pendingLeaseTimeout = DEFAULT_PENDING_LEASE_TIMEOUT;
    private volatile Duration leaseHeartbeatInterval;
    private volatile Clock clock = Clock.system(DEFAULT_BUSINESS_ZONE);
    private volatile boolean customClockConfigured = false;
    private volatile LocalDateTime lastReminderScanAt;

    private final Set<Long> queuedScheduleNotifications = ConcurrentHashMap.newKeySet();
    private final Queue<QueuedEmailItem> pendingQueue = new ConcurrentLinkedQueue<>();
    private final Set<Long> inFlightPublishLogIds = ConcurrentHashMap.newKeySet();
    private final Map<Long, List<NotificationDispatchRecord>> dispatchedBySchedule = new ConcurrentHashMap<>();
    private final Set<String> sentReminderKeys = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService leaseHeartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ess-email-lease-heartbeat");
        t.setDaemon(true);
        return t;
    });
    private volatile CompletableFuture<Void> lastAsyncDispatch = CompletableFuture.completedFuture(null);

    @PreDestroy
    public void shutdownLeaseHeartbeat() {
        leaseHeartbeatExecutor.shutdownNow();
    }

    @Autowired(required = false)
    public void setNotificationDispatchLogRepository(NotificationDispatchLogRepository notificationDispatchLogRepository) {
        this.notificationDispatchLogRepository = notificationDispatchLogRepository;
    }

    @Autowired(required = false)
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }

    @Autowired(required = false)
    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    public void setRetryBackoffMs(long retryBackoffMs) {
        this.retryBackoffMs = Math.max(0L, retryBackoffMs);
    }

    public void setPendingLeaseTimeout(Duration pendingLeaseTimeout) {
        if (pendingLeaseTimeout != null && !pendingLeaseTimeout.isNegative() && !pendingLeaseTimeout.isZero()) {
            this.pendingLeaseTimeout = pendingLeaseTimeout;
        }
    }

    public void setLeaseHeartbeatInterval(Duration leaseHeartbeatInterval) {
        if (leaseHeartbeatInterval != null && !leaseHeartbeatInterval.isNegative() && !leaseHeartbeatInterval.isZero()) {
            this.leaseHeartbeatInterval = leaseHeartbeatInterval;
        }
    }

    @Autowired(required = false)
    public void setClock(Clock clock) {
        if (clock != null) {
            this.clock = clock;
            this.customClockConfigured = true;
        }
    }

    @Value("${app.timezone:Asia/Ho_Chi_Minh}")
    public void setBusinessTimezone(String timezoneId) {
        if (timezoneId != null && !timezoneId.isBlank()) {
            this.clock = Clock.system(ZoneId.of(timezoneId.trim()));
            this.customClockConfigured = false;
        }
    }

    private long resolveHeartbeatIntervalMs() {
        Duration configured = this.leaseHeartbeatInterval;
        if (configured != null) {
            return Math.max(10L, configured.toMillis());
        }
        return Math.max(1000L, pendingLeaseTimeout.toMillis() / 3L);
    }

    private ScheduledFuture<?> startLeaseHeartbeat(Long logId, long activeLeaseVersion) {
        if (logId == null || notificationDispatchLogRepository == null || leaseHeartbeatExecutor.isShutdown()) {
            return null;
        }
        long intervalMs = resolveHeartbeatIntervalMs();
        return leaseHeartbeatExecutor.scheduleWithFixedDelay(() -> {
            try {
                int renewed = notificationDispatchLogRepository.renewPendingLease(
                        logId, activeLeaseVersion, nowInBusinessZone());
                if (renewed != 1) {
                    log.debug("[EmailNotification] Lease heartbeat stopped for log #{} (version={})",
                            logId, activeLeaseVersion);
                }
            } catch (Exception ex) {
                log.debug("[EmailNotification] Lease heartbeat skipped for log #{}: {}", logId, ex.getMessage());
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    private LocalDateTime nowInBusinessZone() {
        return LocalDateTime.now(clock);
    }

    private LocalDate todayInBusinessZone() {
        return LocalDate.now(clock);
    }

    public CompletableFuture<Void> getLastAsyncDispatch() {
        return lastAsyncDispatch;
    }

    @Autowired(required = false)
    public void setExamSessionRepository(ExamSessionRepository examSessionRepository) {
        this.examSessionRepository = examSessionRepository;
    }

    @Autowired(required = false)
    public void setUserRepository(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    public void setMailDeliveryClient(MailDeliveryClient mailDeliveryClient) {
        this.mailDeliveryClient = mailDeliveryClient;
    }

    @Override
    @Transactional
    public void sendPublicationNotification(Long scheduleId) {
        if (scheduleId == null) {
            return;
        }
        List<NotificationTask> tasksToEnqueue = collectPublicationTasks(scheduleId);
        List<QueuedEmailItem> persistedItems = persistPendingPublishOutbox(tasksToEnqueue);

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            queuedScheduleNotifications.add(scheduleId);
                            dispatchedBySchedule.put(scheduleId, new CopyOnWriteArrayList<>());
                            pendingQueue.addAll(persistedItems);
                            lastAsyncDispatch = CompletableFuture.runAsync(() -> processPendingQueue());
                        }
                    });
        } else {
            queuedScheduleNotifications.add(scheduleId);
            dispatchedBySchedule.put(scheduleId, new CopyOnWriteArrayList<>());
            pendingQueue.addAll(persistedItems);
            processPendingQueue();
        }
    }

    private List<NotificationTask> collectPublicationTasks(Long scheduleId) {
        List<NotificationTask> tasks = new ArrayList<>();
        if (examSessionRepository == null) {
            return tasks;
        }
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId);
        Set<String> enqueuedInvigilatorEmails = new LinkedHashSet<>();
        Set<String> enqueuedStudentEmails = new LinkedHashSet<>();

        for (ExamSession session : sessions) {
            if (session.getInvigilators() != null) {
                for (Invigilator inv : session.getInvigilators()) {
                    String email = resolveInvigilatorEmail(inv);
                    if (email != null && enqueuedInvigilatorEmails.add(email.toLowerCase(Locale.ROOT))) {
                        tasks.add(new NotificationTask(
                                scheduleId,
                                email,
                                "INVIGILATOR",
                                "[ESS] Thông báo lịch coi thi chính thức #" + scheduleId,
                                "Lịch coi thi #" + scheduleId + " đã được công bố chính thức. Vui lòng đăng nhập cổng giảng viên để xem chi tiết."
                        ));
                    }
                }
            }
            if (session.getRegistrations() != null) {
                for (StudentRegistration reg : session.getRegistrations()) {
                    String email = resolveStudentEmail(reg);
                    if (email != null && enqueuedStudentEmails.add(email.toLowerCase(Locale.ROOT))) {
                        tasks.add(new NotificationTask(
                                scheduleId,
                                email,
                                "STUDENT",
                                "[ESS] Thông báo lịch thi chính thức #" + scheduleId,
                                "Lịch thi cá nhân #" + scheduleId + " đã được công bố chính thức. Vui lòng đăng nhập cổng sinh viên để xem SBD và phòng thi."
                        ));
                    }
                }
            }
        }
        return tasks;
    }

    private List<QueuedEmailItem> persistPendingPublishOutbox(List<NotificationTask> tasks) {
        List<QueuedEmailItem> persisted = new ArrayList<>(tasks.size());
        for (NotificationTask task : tasks) {
            NotificationDispatchLog pendingLog = persistPendingLog(task);
            long leaseVersion = pendingLog != null ? pendingLog.getLeaseVersion() : 0L;
            persisted.add(new QueuedEmailItem(task, pendingLog, leaseVersion));
        }
        return persisted;
    }

    public int processPendingQueue() {
        int processed = 0;
        List<QueuedEmailItem> batch = new ArrayList<>(BATCH_SIZE);
        QueuedEmailItem item;
        while ((item = pendingQueue.poll()) != null) {
            batch.add(item);
            if (batch.size() >= BATCH_SIZE) {
                processed += processBatch(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            processed += processBatch(batch);
        }
        return processed;
    }

    private int processBatch(List<QueuedEmailItem> batch) {
        int processed = 0;
        for (QueuedEmailItem item : batch) {
            Long logId = item.existingLog() != null ? item.existingLog().getId() : null;
            if (logId != null && !inFlightPublishLogIds.add(logId)) {
                continue;
            }
            try {
                long activeLeaseVersion = item.expectedLeaseVersion();
                if (logId != null && notificationDispatchLogRepository != null) {
                    long nextLeaseVersion = activeLeaseVersion + 1L;
                    int claimed = notificationDispatchLogRepository.claimPendingPublishForDelivery(
                            logId, activeLeaseVersion, nextLeaseVersion, nowInBusinessZone());
                    if (claimed != 1) {
                        continue;
                    }
                    activeLeaseVersion = nextLeaseVersion;
                    item.existingLog().setLeaseVersion(activeLeaseVersion);
                }

                processed++;
                NotificationTask task = item.task();
                List<NotificationDispatchRecord> records =
                        dispatchedBySchedule.computeIfAbsent(task.scheduleId(), k -> new CopyOnWriteArrayList<>());

                String idempotencyKey = logId != null
                        ? "publish-" + task.scheduleId() + "-" + logId
                        : "publish-" + task.scheduleId() + "-" + task.toEmail().trim().toLowerCase(Locale.ROOT);
                ScheduledFuture<?> heartbeat = startLeaseHeartbeat(logId, activeLeaseVersion);
                DeliveryOutcome outcome;
                try {
                    outcome = deliverWithRetry(
                            task.toEmail(), task.subject(), task.body(), idempotencyKey, logId, activeLeaseVersion);
                } finally {
                    if (heartbeat != null) {
                        heartbeat.cancel(false);
                    }
                }
                LocalDateTime now = nowInBusinessZone();
                String finalStatus = outcome.sent() ? STATUS_SENT : STATUS_FAILED;

                NotificationDispatchRecord rec = new NotificationDispatchRecord(
                        task.scheduleId(), task.toEmail(), task.recipientRole(), task.subject(),
                        finalStatus, outcome.errorMessage(), now);
                records.add(rec);
                if (logId != null && notificationDispatchLogRepository != null) {
                    int completed = notificationDispatchLogRepository.completePublishDelivery(
                            logId, activeLeaseVersion, finalStatus, outcome.retryCount(), outcome.errorMessage(), now, now);
                    if (completed == 1) {
                        NotificationDispatchLog existing = item.existingLog();
                        existing.setStatus(finalStatus);
                        existing.setRetryCount(outcome.retryCount());
                        existing.setErrorMessage(outcome.errorMessage());
                        existing.setDispatchedAt(now);
                        existing.setUpdatedAt(now);
                    }
                } else {
                    updateOrPersistPublishLog(item.existingLog(), task, finalStatus, outcome.retryCount(), outcome.errorMessage(), now);
                }
            } finally {
                if (logId != null) {
                    inFlightPublishLogIds.remove(logId);
                }
            }
        }
        return processed;
    }

    /**
     * Retries transient delivery errors up to MAX_RETRY_ATTEMPTS times before marking FAILED.
     */
    private DeliveryOutcome deliverWithRetry(
            String toEmail,
            String subject,
            String body,
            String idempotencyKey,
            Long logId,
            long activeLeaseVersion
    ) {
        if (mailDeliveryClient == null) {
            return new DeliveryOutcome(false, 0, "Dịch vụ gửi email (MailDeliveryClient) chưa được cấu hình.");
        }
        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_RETRY_ATTEMPTS; attempt++) {
            if (attempt > 1 && logId != null && notificationDispatchLogRepository != null) {
                int stillOwned = notificationDispatchLogRepository.renewPendingLease(
                        logId, activeLeaseVersion, nowInBusinessZone());
                if (stillOwned != 1) {
                    log.warn("[EmailNotification] Dừng retry gửi email tới {} vì lease của log #{} đã chuyển sang tiến trình khác.",
                            toEmail, logId);
                    return new DeliveryOutcome(false, attempt - 1, "Lease reclaimed by another worker");
                }
            }
            try {
                if (mailDeliveryClient instanceof MailDeliveryClient.DefaultMailDeliveryClient defaultClient) {
                    defaultClient.send(toEmail, subject, body, idempotencyKey);
                } else {
                    mailDeliveryClient.send(toEmail, subject, body);
                }
                return new DeliveryOutcome(true, attempt - 1, null);
            } catch (Exception ex) {
                lastException = ex;
                log.warn("[EmailNotification] Gửi email tới {} thất bại (lần {}/{}): {}",
                        toEmail, attempt, MAX_RETRY_ATTEMPTS, ex.getMessage());
                if (attempt < MAX_RETRY_ATTEMPTS && retryBackoffMs > 0L) {
                    try {
                        Thread.sleep(retryBackoffMs);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        String message = lastException != null && lastException.getMessage() != null
                ? lastException.getMessage()
                : "Gửi email thất bại sau " + MAX_RETRY_ATTEMPTS + " lần thử.";
        log.error("[EmailNotification] Gửi email tới {} thất bại hoàn toàn sau {} lần thử: {}",
                toEmail, MAX_RETRY_ATTEMPTS, message);
        return new DeliveryOutcome(false, MAX_RETRY_ATTEMPTS, message);
    }

    private NotificationDispatchLog persistPendingLog(NotificationTask task) {
        if (notificationDispatchLogRepository == null || task == null) {
            return null;
        }
        LocalDateTime now = nowInBusinessZone();
        return notificationDispatchLogRepository.save(NotificationDispatchLog.builder()
                .scheduleId(task.scheduleId())
                .notificationType(TYPE_PUBLISH)
                .recipient(task.toEmail())
                .recipientRole(task.recipientRole())
                .subject(truncate(task.subject(), MAX_SUBJECT_LENGTH))
                .body(task.body())
                .status(STATUS_PENDING)
                .retryCount(0)
                .errorMessage(null)
                .dispatchedAt(now)
                .updatedAt(now)
                .build());
    }

    private void updateOrPersistPublishLog(
            NotificationDispatchLog existingLog,
            NotificationTask task,
            String status,
            int retryCount,
            String errorMessage,
            LocalDateTime timestamp
    ) {
        if (notificationDispatchLogRepository == null) {
            return;
        }
        try {
            NotificationDispatchLog logEntity = existingLog != null
                    ? existingLog
                    : NotificationDispatchLog.builder()
                            .scheduleId(task.scheduleId())
                            .notificationType(TYPE_PUBLISH)
                            .recipient(task.toEmail())
                            .recipientRole(task.recipientRole())
                            .subject(task.subject())
                            .body(task.body())
                            .build();
            logEntity.setStatus(status);
            logEntity.setRetryCount(retryCount);
            logEntity.setErrorMessage(errorMessage);
            logEntity.setDispatchedAt(timestamp);
            logEntity.setUpdatedAt(timestamp);
            notificationDispatchLogRepository.save(logEntity);
        } catch (Exception ex) {
            log.warn("[EmailNotification] Không thể cập nhật log gửi email vào DB cho lịch #{}: {}",
                    task.scheduleId(), ex.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public PublishEmailQueueSummaryDTO getPublishQueueSummary() {
        if (notificationDispatchLogRepository == null) {
            return PublishEmailQueueSummaryDTO.builder()
                    .sentCount(0)
                    .pendingCount(pendingQueue.size())
                    .failedCount(0)
                    .recentLogs(Collections.emptyList())
                    .build();
        }
        long sentCount = notificationDispatchLogRepository.countByNotificationTypeAndStatus(TYPE_PUBLISH, STATUS_SENT);
        long pendingCount = notificationDispatchLogRepository.countByNotificationTypeAndStatus(TYPE_PUBLISH, STATUS_PENDING);
        long failedCount = notificationDispatchLogRepository.countByNotificationTypeAndStatus(TYPE_PUBLISH, STATUS_FAILED);

        List<EmailQueueLogItemDTO> recentLogs = notificationDispatchLogRepository
                .findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc(TYPE_PUBLISH)
                .stream()
                .map(entry -> EmailQueueLogItemDTO.builder()
                        .id(entry.getId())
                        .recipientEmail(entry.getRecipient())
                        .subject(entry.getSubject())
                        .status(entry.getStatus())
                        .errorMessage(entry.getErrorMessage())
                        .retryCount(entry.getRetryCount())
                        .updatedAt(formatTimestamp(entry.getUpdatedAt() != null ? entry.getUpdatedAt() : entry.getDispatchedAt()))
                        .build())
                .toList();

        return PublishEmailQueueSummaryDTO.builder()
                .sentCount(sentCount)
                .pendingCount(pendingCount)
                .failedCount(failedCount)
                .recentLogs(recentLogs)
                .build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverPendingPublishEmailsOnStartup() {
        if (notificationDispatchLogRepository == null) {
            return;
        }
        lastAsyncDispatch = CompletableFuture.runAsync(() -> {
            try {
                int recovered = recoverStalePendingPublishEmails(nowInBusinessZone());
                if (recovered > 0) {
                    log.info("[EmailNotification] Khôi phục và gửi lại {} email công bố bị kẹt PENDING khi khởi động.", recovered);
                }
            } catch (Exception ex) {
                log.warn("[EmailNotification] Không thể khôi phục email PENDING khi khởi động: {}", ex.getMessage());
            }
        });
    }

    @Scheduled(
            fixedDelayString = "${app.notification.publish-recovery-delay-ms:60000}",
            initialDelayString = "${app.notification.publish-recovery-initial-delay-ms:60000}"
    )
    public void sweepStalePendingPublishEmails() {
        if (notificationDispatchLogRepository == null) {
            return;
        }
        try {
            int recovered = recoverStalePendingPublishEmails(nowInBusinessZone());
            if (recovered > 0) {
                log.info("[EmailNotification] Quét định kỳ đã khôi phục {} email công bố bị kẹt PENDING.", recovered);
            }
        } catch (Exception ex) {
            log.warn("[EmailNotification] Quét định kỳ email PENDING gặp lỗi: {}", ex.getMessage());
        }
    }

    public int recoverStalePendingPublishEmails(LocalDateTime referenceNow) {
        if (notificationDispatchLogRepository == null) {
            return 0;
        }
        LocalDateTime now = referenceNow != null ? referenceNow : nowInBusinessZone();
        LocalDateTime staleCutoff = now.minus(pendingLeaseTimeout);
        List<NotificationDispatchLog> stalePendingLogs = notificationDispatchLogRepository
                .findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(TYPE_PUBLISH, STATUS_PENDING, staleCutoff);
        if (stalePendingLogs == null || stalePendingLogs.isEmpty()) {
            return 0;
        }
        int requeued = enqueueStalePendingPublishLogs(stalePendingLogs, staleCutoff, now);
        if (requeued > 0) {
            processPendingQueue();
        }
        return requeued;
    }

    public int retryFailedPublishEmails() {
        return retryFailedPublishEmails(nowInBusinessZone());
    }

    public int retryFailedPublishEmails(LocalDateTime referenceNow) {
        if (notificationDispatchLogRepository == null) {
            return 0;
        }
        LocalDateTime now = referenceNow != null ? referenceNow : nowInBusinessZone();
        LocalDateTime staleCutoff = now.minus(pendingLeaseTimeout);
        List<NotificationDispatchLog> failedLogs = notificationDispatchLogRepository
                .findByNotificationTypeAndStatusOrderByIdAsc(TYPE_PUBLISH, STATUS_FAILED);
        List<NotificationDispatchLog> stalePendingLogs = notificationDispatchLogRepository
                .findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(TYPE_PUBLISH, STATUS_PENDING, staleCutoff);

        int totalRequeued = 0;
        if (failedLogs != null) {
            for (NotificationDispatchLog failedLog : failedLogs) {
                if (failedLog.getId() != null) {
                    int claimed = notificationDispatchLogRepository.claimFailedLogForRetry(failedLog.getId(), now);
                    if (claimed != 1) {
                        continue;
                    }
                    failedLog.setLeaseVersion(failedLog.getLeaseVersion() + 1L);
                } else {
                    failedLog.setStatus(STATUS_PENDING);
                    failedLog.setErrorMessage(null);
                    failedLog.setUpdatedAt(now);
                    notificationDispatchLogRepository.save(failedLog);
                }
                failedLog.setStatus(STATUS_PENDING);
                failedLog.setErrorMessage(null);
                failedLog.setUpdatedAt(now);
                enqueueExistingPublishLog(failedLog);
                totalRequeued++;
            }
        }
        if (stalePendingLogs != null && !stalePendingLogs.isEmpty()) {
            totalRequeued += enqueueStalePendingPublishLogs(stalePendingLogs, staleCutoff, now);
        }
        if (totalRequeued > 0) {
            lastAsyncDispatch = CompletableFuture.runAsync(this::processPendingQueue);
        }
        return totalRequeued;
    }

    private int enqueueStalePendingPublishLogs(
            List<NotificationDispatchLog> stalePendingLogs,
            LocalDateTime staleCutoff,
            LocalDateTime now
    ) {
        int reclaimedCount = 0;
        for (NotificationDispatchLog staleLog : stalePendingLogs) {
            if (staleLog.getId() != null) {
                if (inFlightPublishLogIds.contains(staleLog.getId())) {
                    continue;
                }
                int updated = notificationDispatchLogRepository.reclaimStalePendingLog(staleLog.getId(), staleCutoff, now);
                if (updated == 0) {
                    continue;
                }
                staleLog.setLeaseVersion(staleLog.getLeaseVersion() + 1L);
            }
            staleLog.setStatus(STATUS_PENDING);
            staleLog.setErrorMessage(null);
            staleLog.setUpdatedAt(now);
            enqueueExistingPublishLog(staleLog);
            reclaimedCount++;
        }
        return reclaimedCount;
    }

    private void enqueueExistingPublishLog(NotificationDispatchLog logEntry) {
        String body = (logEntry.getBody() != null && !logEntry.getBody().isBlank())
                ? logEntry.getBody()
                : "Lịch thi #" + logEntry.getScheduleId() + " đã được công bố chính thức. Vui lòng đăng nhập cổng thông tin để xem chi tiết.";
        NotificationTask task = new NotificationTask(
                logEntry.getScheduleId(),
                logEntry.getRecipient(),
                logEntry.getRecipientRole(),
                logEntry.getSubject(),
                body
        );
        pendingQueue.add(new QueuedEmailItem(task, logEntry, logEntry.getLeaseVersion()));
    }

    @Scheduled(cron = "0 0 * * * *", zone = "${app.timezone:Asia/Ho_Chi_Minh}")
    public void scanAndSend24hReminders() {
        int sent = scanAndSend24hReminders(nowInBusinessZone(), null);
        log.info("[EmailNotification] Hoàn tất quét nhắc lịch thi trước 24 giờ: đã gửi {} email.", sent);
    }

    public int scanAndSend24hReminders(Long termId) {
        return scanAndSend24hReminders(nowInBusinessZone(), termId);
    }

    public String getLastReminder24hScanAtFormatted() {
        return formatTimestamp(lastReminderScanAt);
    }

    public Reminder24hSummaryDTO triggerManual24hReminderScan(Long termId) {
        int sentNow = scanAndSend24hReminders(nowInBusinessZone(), termId);
        Reminder24hSummaryDTO summary = getReminder24hSummary();
        summary.setSentCount(sentNow);
        return summary;
    }

    private record ReminderCandidate(
            Long scheduleId,
            Long sessionId,
            String toEmail,
            String recipientRole,
            String subject,
            String body,
            String examLabel
    ) {}

    public int scanAndSend24hReminders(LocalDateTime referenceNow, Long scheduleIdFilter) {
        LocalDateTime eligibilityTime = referenceNow != null ? referenceNow : nowInBusinessZone();
        Instant scanStartedAt = Instant.now();
        this.lastReminderScanAt = eligibilityTime;
        if (examSessionRepository == null) {
            return 0;
        }

        List<ReminderCandidate> candidates = loadReminderCandidates(eligibilityTime, scheduleIdFilter);
        int totalSent = 0;
        for (ReminderCandidate candidate : candidates) {
            LocalDateTime claimTime = resolvePerRecipientClaimTime(referenceNow, scanStartedAt);
            if (dispatchReminderEmail(
                    candidate.scheduleId(),
                    candidate.sessionId(),
                    candidate.toEmail(),
                    candidate.recipientRole(),
                    candidate.subject(),
                    candidate.body(),
                    candidate.examLabel(),
                    claimTime
            )) {
                totalSent++;
            }
        }
        return totalSent;
    }

    private LocalDateTime resolvePerRecipientClaimTime(LocalDateTime explicitReferenceNow, Instant scanStartedAt) {
        if (explicitReferenceNow == null || customClockConfigured) {
            return nowInBusinessZone();
        }
        Duration elapsed = Duration.between(scanStartedAt, Instant.now());
        return elapsed.isNegative() ? explicitReferenceNow : explicitReferenceNow.plus(elapsed);
    }

    /**
     * Loads eligible 24h reminder candidates inside a short read-only transaction so lazy Hibernate
     * associations initialize safely on @Scheduled / background threads without holding a DB session during SMTP.
     */
    private List<ReminderCandidate> loadReminderCandidates(LocalDateTime now, Long scheduleIdFilter) {
        if (transactionManager != null) {
            TransactionTemplate readOnlyTx = new TransactionTemplate(transactionManager);
            readOnlyTx.setReadOnly(true);
            readOnlyTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            List<ReminderCandidate> loaded = readOnlyTx.execute(status -> collectReminderCandidates(now, scheduleIdFilter));
            return loaded != null ? loaded : Collections.emptyList();
        }
        return collectReminderCandidates(now, scheduleIdFilter);
    }

    private List<ReminderCandidate> collectReminderCandidates(LocalDateTime now, Long scheduleIdFilter) {
        List<ExamSession> candidateSessions = scheduleIdFilter != null
                ? examSessionRepository.findByExamScheduleId(scheduleIdFilter)
                : examSessionRepository.findAll();
        if (candidateSessions == null || candidateSessions.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Long, Map<Integer, ExamSlotConfig>> slotConfigCache = new HashMap<>();
        List<ReminderCandidate> candidates = new ArrayList<>();

        for (ExamSession session : candidateSessions) {
            if (!isSessionEligibleFor24hReminder(session, now, slotConfigCache)) {
                continue;
            }
            ExamSchedule schedule = session.getExamSchedule();
            Map<Integer, ExamSlotConfig> slotConfigs = slotConfigCache.getOrDefault(
                    schedule.getId(), Collections.emptyMap());
            String formattedSlot = ExamSlotTimeResolver.formatTimeSlot(
                    session.getTimeSlot(), session.getDurationMinutes(), slotConfigs);
            String examDateStr = session.getExamDate().format(DATE_FORMATTER);
            String subjectLabel = formatSubjectLabel(session.getSubject());
            String roomCode = session.getRoom() != null && session.getRoom().getRoomCode() != null
                    ? session.getRoom().getRoomCode()
                    : "Chưa phân phòng";
            String examLabel = subjectLabel + " | " + examDateStr + " | " + formattedSlot + " | Phòng " + roomCode;

            if (session.getRegistrations() != null) {
                for (StudentRegistration reg : session.getRegistrations()) {
                    String email = resolveStudentEmail(reg);
                    if (email == null) {
                        continue;
                    }
                    String sbdText = (reg.getSbd() != null && !reg.getSbd().isBlank()) ? reg.getSbd().trim() : "Chưa cấp SBD";
                    String emailSubject = "[ESS] Nhắc lịch thi trước 24 giờ - " + subjectLabel;
                    String emailBody = String.join("\n",
                            "Kính gửi sinh viên " + (reg.getFullName() != null ? reg.getFullName() : reg.getMssv()) + ",",
                            "Hệ thống nhắc bạn lịch thi sắp diễn ra trong 24 giờ tới:",
                            "- Môn thi: " + subjectLabel,
                            "- Ngày thi: " + examDateStr,
                            "- Ca thi: " + formattedSlot,
                            "- Phòng thi: " + roomCode,
                            "- Số báo danh (SBD): " + sbdText,
                            "Vui lòng có mặt trước giờ thi ít nhất 15 phút và mang theo thẻ sinh viên."
                    );
                    candidates.add(new ReminderCandidate(
                            schedule.getId(), session.getId(), email, "STUDENT", emailSubject, emailBody, examLabel));
                }
            }

            if (session.getInvigilators() != null) {
                List<Invigilator> sessionInvigilators = session.getInvigilators();
                for (Invigilator inv : sessionInvigilators) {
                    String email = resolveInvigilatorEmail(inv);
                    if (email == null) {
                        continue;
                    }
                    String coInvigilators = sessionInvigilators.size() == 1
                            && ExamStaffingPolicy.requiredForSession(session) == 1
                            ? "Không yêu cầu" : resolveCoInvigilators(sessionInvigilators, inv);
                    String emailSubject = "[ESS] Nhắc lịch coi thi trước 24 giờ - " + subjectLabel;
                    String emailBody = String.join("\n",
                            "Kính gửi giảng viên " + (inv.getFullName() != null ? inv.getFullName() : inv.getTeacherCode()) + ",",
                            "Hệ thống nhắc lịch coi thi sắp diễn ra trong 24 giờ tới:",
                            "- Môn thi: " + subjectLabel,
                            "- Ngày thi: " + examDateStr,
                            "- Ca thi: " + formattedSlot,
                            "- Phòng thi: " + roomCode,
                            "- Bạn cùng coi thi: " + coInvigilators,
                            "Vui lòng có mặt tại phòng Hội đồng thi trước giờ thi ít nhất 15 phút để nhận đề."
                    );
                    candidates.add(new ReminderCandidate(
                            schedule.getId(), session.getId(), email, "INVIGILATOR", emailSubject, emailBody, examLabel));
                }
            }
        }
        return candidates;
    }

    private boolean isSessionEligibleFor24hReminder(
            ExamSession session,
            LocalDateTime referenceNow,
            Map<Long, Map<Integer, ExamSlotConfig>> slotConfigCache
    ) {
        if (session == null || session.getExamDate() == null || session.getExamSchedule() == null) {
            return false;
        }
        ExamSchedule schedule = session.getExamSchedule();
        if (!"PUBLISHED".equalsIgnoreCase(schedule.getStatus())
                || !ExamStaffingPolicy.isSupportedPolicyVersion(schedule.getPolicyVersion())) {
            return false;
        }
        Map<Integer, ExamSlotConfig> slotConfigs = slotConfigCache.computeIfAbsent(
                schedule.getId(),
                id -> ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule)
        );
        LocalTime startTime = ExamSlotTimeResolver.resolveStartTime(session.getTimeSlot(), slotConfigs);
        if (startTime == null) {
            return false;
        }
        LocalDateTime sessionStart = LocalDateTime.of(session.getExamDate(), startTime);
        Duration untilStart = Duration.between(referenceNow, sessionStart);
        Duration minUntilStart = REMINDER_LEAD_TIME.minus(REMINDER_CATCHUP_WINDOW);
        return !untilStart.isNegative()
                && untilStart.compareTo(REMINDER_LEAD_TIME) <= 0
                && untilStart.compareTo(minUntilStart) >= 0;
    }

    private record ClaimedReminder(
            NotificationDispatchLog logEntity,
            String dedupKey,
            long activeLeaseVersion
    ) {}

    /**
     * Atomically claims (REMINDER_24H, sessionId, recipient) both in-memory and in DB as PENDING
     * BEFORE SMTP dispatch so concurrent cron/manual scans or multi-node instances cannot send duplicates.
     */
    private Optional<ClaimedReminder> tryClaimReminderSlot(
            Long scheduleId,
            Long sessionId,
            String toEmail,
            String recipientRole,
            String subject,
            String body,
            String examLabel,
            LocalDateTime claimTime
    ) {
        if (toEmail == null || toEmail.isBlank()) {
            return Optional.empty();
        }
        String normalizedEmail = toEmail.trim();
        String safeSubject = truncate(subject, MAX_SUBJECT_LENGTH);
        String safeExamLabel = truncate(examLabel, MAX_EXAM_LABEL_LENGTH);
        String dedupKey = sessionId != null ? buildReminderKey(sessionId, normalizedEmail) : null;
        if (dedupKey != null && !sentReminderKeys.add(dedupKey)) {
            return Optional.empty();
        }

        if (notificationDispatchLogRepository == null) {
            return Optional.of(new ClaimedReminder(null, dedupKey, 0L));
        }

        try {
            if (sessionId != null) {
                Optional<NotificationDispatchLog> existingOpt = notificationDispatchLogRepository
                        .findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                                TYPE_REMINDER_24H, sessionId, normalizedEmail);
                if (existingOpt != null && existingOpt.isPresent()) {
                    NotificationDispatchLog existing = existingOpt.get();
                    if (STATUS_SENT.equalsIgnoreCase(existing.getStatus())) {
                        return Optional.empty();
                    }
                    if (STATUS_PENDING.equalsIgnoreCase(existing.getStatus())) {
                        LocalDateTime staleCutoff = claimTime.minus(pendingLeaseTimeout);
                        LocalDateTime lastTouched = existing.getUpdatedAt() != null
                                ? existing.getUpdatedAt()
                                : existing.getDispatchedAt();
                        boolean leaseExpired = lastTouched == null || !lastTouched.isAfter(staleCutoff);
                        if (!leaseExpired) {
                            releaseReminderKey(dedupKey);
                            return Optional.empty();
                        }
                        long nextLeaseVersion = existing.getLeaseVersion();
                        if (existing.getId() != null) {
                            int reclaimed = notificationDispatchLogRepository
                                    .reclaimStalePendingLog(existing.getId(), staleCutoff, claimTime);
                            if (reclaimed == 0) {
                                releaseReminderKey(dedupKey);
                                return Optional.empty();
                            }
                            nextLeaseVersion = existing.getLeaseVersion() + 1L;
                            existing.setLeaseVersion(nextLeaseVersion);
                        }
                        existing.setStatus(STATUS_PENDING);
                        existing.setErrorMessage(null);
                        existing.setExamLabel(safeExamLabel);
                        existing.setSubject(safeSubject);
                        existing.setBody(body);
                        existing.setUpdatedAt(claimTime);
                        return Optional.of(new ClaimedReminder(existing, dedupKey, nextLeaseVersion));
                    }
                    if (!STATUS_FAILED.equalsIgnoreCase(existing.getStatus())) {
                        releaseReminderKey(dedupKey);
                        return Optional.empty();
                    }
                    if (existing.getId() != null) {
                        int claimedCount = notificationDispatchLogRepository
                                .claimFailedLogForRetry(existing.getId(), claimTime);
                        if (claimedCount != 1) {
                            releaseReminderKey(dedupKey);
                            return Optional.empty();
                        }
                        long nextLeaseVersion = existing.getLeaseVersion() + 1L;
                        existing.setLeaseVersion(nextLeaseVersion);
                        existing.setStatus(STATUS_PENDING);
                        existing.setErrorMessage(null);
                        existing.setExamLabel(safeExamLabel);
                        existing.setSubject(safeSubject);
                        existing.setBody(body);
                        existing.setUpdatedAt(claimTime);
                        return Optional.of(new ClaimedReminder(existing, dedupKey, nextLeaseVersion));
                    }
                    existing.setStatus(STATUS_PENDING);
                    existing.setErrorMessage(null);
                    existing.setExamLabel(safeExamLabel);
                    existing.setSubject(safeSubject);
                    existing.setBody(body);
                    existing.setUpdatedAt(claimTime);
                    NotificationDispatchLog claimed = notificationDispatchLogRepository.saveAndFlush(existing);
                    NotificationDispatchLog resolved = claimed != null ? claimed : existing;
                    return Optional.of(new ClaimedReminder(resolved, dedupKey, resolved.getLeaseVersion()));
                }

                if (notificationDispatchLogRepository
                        .existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                                TYPE_REMINDER_24H, sessionId, normalizedEmail, STATUS_SENT)) {
                    return Optional.empty();
                }
            }

            NotificationDispatchLog pendingEntry = NotificationDispatchLog.builder()
                    .scheduleId(scheduleId)
                    .sessionId(sessionId)
                    .notificationType(TYPE_REMINDER_24H)
                    .examLabel(safeExamLabel)
                    .recipient(normalizedEmail)
                    .recipientRole(recipientRole)
                    .subject(safeSubject)
                    .body(body)
                    .status(STATUS_PENDING)
                    .retryCount(0)
                    .leaseVersion(0L)
                    .errorMessage(null)
                    .dispatchedAt(claimTime)
                    .updatedAt(claimTime)
                    .build();
            NotificationDispatchLog claimed = notificationDispatchLogRepository.saveAndFlush(pendingEntry);
            NotificationDispatchLog resolved = claimed != null ? claimed : pendingEntry;
            return Optional.of(new ClaimedReminder(resolved, dedupKey, resolved.getLeaseVersion()));
        } catch (DataIntegrityViolationException integrityEx) {
            releaseReminderKey(dedupKey);
            if (isDuplicateKeyViolation(integrityEx)) {
                log.debug("[EmailNotification] Bỏ qua nhắc lịch 24h trùng lặp cho ca #{} -> {}: {}",
                        sessionId, normalizedEmail, integrityEx.getMessage());
            } else {
                log.error("[EmailNotification] Lỗi toàn vẹn dữ liệu khi lưu log nhắc lịch 24h cho ca #{} -> {}: {}",
                        sessionId, normalizedEmail, integrityEx.getMessage());
            }
            return Optional.empty();
        } catch (Exception ex) {
            releaseReminderKey(dedupKey);
            log.warn("[EmailNotification] Không thể giữ chỗ (claim) log nhắc lịch 24h cho ca #{}: {}",
                    sessionId, ex.getMessage());
            return Optional.empty();
        }
    }

    private void releaseReminderKey(String dedupKey) {
        if (dedupKey != null) {
            sentReminderKeys.remove(dedupKey);
        }
    }

    private boolean isDuplicateKeyViolation(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof DuplicateKeyException) {
                return true;
            }
            if (cursor instanceof SQLException sqlEx && sqlEx.getErrorCode() == 1062) {
                return true;
            }
            String msg = cursor.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("duplicate entry")
                        || lower.contains("duplicate key")
                        || lower.contains("uk_notif_logs_reminder_dedup")) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private boolean dispatchReminderEmail(
            Long scheduleId,
            Long sessionId,
            String toEmail,
            String recipientRole,
            String subject,
            String body,
            String examLabel,
            LocalDateTime claimTime
    ) {
        Optional<ClaimedReminder> claimOpt = tryClaimReminderSlot(
                scheduleId, sessionId, toEmail, recipientRole, subject, body, examLabel, claimTime);
        if (claimOpt.isEmpty()) {
            return false;
        }
        ClaimedReminder claim = claimOpt.get();
        Long logId = claim.logEntity() != null ? claim.logEntity().getId() : null;
        String idempotencyKey = "reminder24h-" + sessionId + "-"
                + (logId != null ? logId : toEmail.trim().toLowerCase(Locale.ROOT));
        ScheduledFuture<?> heartbeat = startLeaseHeartbeat(logId, claim.activeLeaseVersion());
        DeliveryOutcome outcome;
        try {
            outcome = deliverWithRetry(
                    toEmail.trim(), subject, body, idempotencyKey, logId, claim.activeLeaseVersion());
        } finally {
            if (heartbeat != null) {
                heartbeat.cancel(false);
            }
        }
        String finalStatus = outcome.sent() ? STATUS_SENT : STATUS_FAILED;
        if (!outcome.sent() && claim.dedupKey() != null) {
            sentReminderKeys.remove(claim.dedupKey());
        }
        if (notificationDispatchLogRepository != null && claim.logEntity() != null) {
            try {
                NotificationDispatchLog entry = claim.logEntity();
                LocalDateTime completedAt = nowInBusinessZone();
                String safeExamLabel = truncate(examLabel, MAX_EXAM_LABEL_LENGTH);
                String safeSubject = truncate(subject, MAX_SUBJECT_LENGTH);
                if (entry.getId() != null) {
                    int updated = notificationDispatchLogRepository.completeReminderDelivery(
                            entry.getId(),
                            claim.activeLeaseVersion(),
                            finalStatus,
                            outcome.retryCount(),
                            outcome.errorMessage(),
                            safeExamLabel,
                            safeSubject,
                            body,
                            completedAt,
                            completedAt
                    );
                    if (updated == 1) {
                        entry.setStatus(finalStatus);
                        entry.setRetryCount(outcome.retryCount());
                        entry.setErrorMessage(outcome.errorMessage());
                        entry.setExamLabel(safeExamLabel);
                        entry.setSubject(safeSubject);
                        entry.setBody(body);
                        entry.setDispatchedAt(completedAt);
                        entry.setUpdatedAt(completedAt);
                    }
                } else {
                    entry.setStatus(finalStatus);
                    entry.setRetryCount(outcome.retryCount());
                    entry.setErrorMessage(outcome.errorMessage());
                    entry.setExamLabel(safeExamLabel);
                    entry.setSubject(safeSubject);
                    entry.setBody(body);
                    entry.setDispatchedAt(completedAt);
                    entry.setUpdatedAt(completedAt);
                    notificationDispatchLogRepository.save(entry);
                }
            } catch (Exception ex) {
                log.warn("[EmailNotification] Không thể cập nhật log nhắc lịch 24h cho ca #{}: {}", sessionId, ex.getMessage());
            }
        }
        return outcome.sent();
    }

    @Transactional(readOnly = true)
    public Reminder24hSummaryDTO getReminder24hSummary() {
        String lastScan = formatTimestamp(lastReminderScanAt);
        if (notificationDispatchLogRepository == null) {
            return Reminder24hSummaryDTO.builder()
                    .sentTodayCount(0)
                    .lastScanAt(lastScan)
                    .history(Collections.emptyList())
                    .build();
        }
        LocalDateTime startOfToday = todayInBusinessZone().atStartOfDay();
        long sentToday = notificationDispatchLogRepository
                .countByNotificationTypeAndStatusAndDispatchedAtGreaterThanEqual(TYPE_REMINDER_24H, STATUS_SENT, startOfToday);
        List<NotificationDispatchLog> logs = notificationDispatchLogRepository
                .findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc(TYPE_REMINDER_24H);

        if (lastScan == null && !logs.isEmpty()) {
            lastScan = formatTimestamp(logs.get(0).getDispatchedAt());
        }

        List<Reminder24hHistoryItemDTO> history = logs.stream()
                .map(entry -> {
                    String normalizedStatus = normalizeReminderHistoryStatus(entry.getStatus());
                    return Reminder24hHistoryItemDTO.builder()
                            .id(entry.getId())
                            .recipientEmail(entry.getRecipient())
                            .examLabel(entry.getExamLabel() != null && !entry.getExamLabel().isBlank()
                                    ? entry.getExamLabel()
                                    : entry.getSubject())
                            .sentAt(STATUS_PENDING.equals(normalizedStatus)
                                    ? null
                                    : formatTimestamp(entry.getDispatchedAt()))
                            .status(normalizedStatus)
                            .build();
                })
                .toList();

        return Reminder24hSummaryDTO.builder()
                .sentTodayCount(sentToday)
                .lastScanAt(lastScan)
                .history(history)
                .build();
    }

    private String normalizeReminderHistoryStatus(String rawStatus) {
        if (STATUS_SENT.equalsIgnoreCase(rawStatus)) {
            return STATUS_SENT;
        }
        if (STATUS_PENDING.equalsIgnoreCase(rawStatus)) {
            return STATUS_PENDING;
        }
        return STATUS_FAILED;
    }

    private String resolveCoInvigilators(List<Invigilator> all, Invigilator current) {
        List<String> peers = new ArrayList<>();
        for (Invigilator other : all) {
            if (other == null || other == current) {
                continue;
            }
            if (current.getId() != null && Objects.equals(current.getId(), other.getId())) {
                continue;
            }
            if (current.getTeacherCode() != null && other.getTeacherCode() != null
                    && current.getTeacherCode().equalsIgnoreCase(other.getTeacherCode())) {
                continue;
            }
            String label = other.getFullName() != null && !other.getFullName().isBlank()
                    ? other.getFullName() + (other.getTeacherCode() != null ? " (" + other.getTeacherCode() + ")" : "")
                    : other.getTeacherCode();
            if (label != null && !label.isBlank()) {
                peers.add(label);
            }
        }
        return peers.isEmpty() ? "Chưa phân công" : String.join(", ", peers);
    }

    private String formatSubjectLabel(Subject subject) {
        if (subject == null) {
            return "Môn thi";
        }
        String code = subject.getSubjectCode() != null ? subject.getSubjectCode().trim() : "";
        String name = subject.getSubjectName() != null ? subject.getSubjectName().trim() : "";
        if (!code.isEmpty() && !name.isEmpty()) {
            return code + " - " + name;
        }
        return !name.isEmpty() ? name : (!code.isEmpty() ? code : "Môn thi");
    }

    private String buildReminderKey(Long sessionId, String email) {
        return sessionId + "::" + email.trim().toLowerCase(Locale.ROOT);
    }

    private String formatTimestamp(LocalDateTime timestamp) {
        return timestamp != null ? timestamp.format(DISPLAY_TIMESTAMP_FORMATTER) : null;
    }

    private String resolveInvigilatorEmail(Invigilator inv) {
        if (inv == null) return null;
        if (inv.getEmail() != null && !inv.getEmail().isBlank() && inv.getEmail().contains("@")) {
            return inv.getEmail().trim();
        }
        if (userRepository != null && inv.getTeacherCode() != null && !inv.getTeacherCode().isBlank()) {
            Optional<String> email = userRepository.findByUsername(inv.getTeacherCode().trim())
                    .map(User::getEmail)
                    .filter(e -> e != null && !e.isBlank() && e.contains("@"));
            if (email.isPresent()) return email.get().trim();
        }
        return (inv.getTeacherCode() != null && !inv.getTeacherCode().isBlank())
                ? inv.getTeacherCode().trim().toLowerCase(Locale.ROOT) + "@qnu.edu.vn"
                : null;
    }

    private String resolveStudentEmail(StudentRegistration reg) {
        if (reg == null || reg.getMssv() == null || reg.getMssv().isBlank()) return null;
        String mssv = reg.getMssv().trim();
        if (userRepository != null) {
            Optional<String> email = userRepository.findByUsername(mssv)
                    .map(User::getEmail)
                    .filter(e -> e != null && !e.isBlank() && e.contains("@"));
            if (email.isPresent()) return email.get().trim();
        }
        return mssv.toLowerCase(Locale.ROOT) + "@student.qnu.edu.vn";
    }

    public Set<Long> getQueuedScheduleNotifications() {
        return Collections.unmodifiableSet(queuedScheduleNotifications);
    }

    public List<NotificationDispatchRecord> getDispatchedNotifications(Long scheduleId) {
        if (scheduleId == null) {
            return Collections.emptyList();
        }
        if (notificationDispatchLogRepository != null) {
            try {
                List<NotificationDispatchLog> dbLogs = notificationDispatchLogRepository.findByScheduleIdOrderByIdAsc(scheduleId);
                if (!dbLogs.isEmpty()) {
                    return dbLogs.stream()
                            .map(l -> new NotificationDispatchRecord(
                                    l.getScheduleId(), l.getRecipient(), l.getRecipientRole(),
                                    l.getSubject(), l.getStatus(), l.getErrorMessage(), l.getDispatchedAt()))
                            .toList();
                }
            } catch (Exception ignored) {
            }
        }
        return Collections.unmodifiableList(dispatchedBySchedule.getOrDefault(scheduleId, Collections.emptyList()));
    }
}
