package com.ess.modules.admin.aspect;

import com.ess.modules.admin.dto.AuditDiffPayload;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditLogAspect {

    private static final int MAX_IMMEDIATE_ATTEMPTS = 3;
    private static final int MAX_FLUSH_RETRIES = 5;
    private static final int MAX_PENDING_QUEUE_SIZE = 1000;

    private final AuditLogService auditLogService;

    private final Queue<PendingAuditRecord> pendingAudits = new ConcurrentLinkedQueue<>();
    private final Object flushLock = new Object();

    private record PendingAuditRecord(
            Long userId,
            String action,
            String targetEntity,
            String beforeJson,
            String afterJson,
            String ipAddress,
            int failedFlushCount
    ) {
        PendingAuditRecord withIncrementedFailure() {
            return new PendingAuditRecord(userId, action, targetEntity, beforeJson, afterJson, ipAddress,
                    failedFlushCount + 1);
        }
    }

    @AfterReturning(
            pointcut = "execution(* com.ess.modules.solver.optimizer.ScheduleOptimizationService.queueAutoScheduling(..)) && args(req)",
            returning = "jobId"
    )
    public void auditCreateSchedule(ScheduleRequestDTO req, Object jobId) {
        String term = req != null && req.getAcademicTerm() != null ? req.getAcademicTerm() : "unknown";
        Map<String, Object> afterState = new LinkedHashMap<>();
        afterState.put("jobId", jobId != null ? jobId.toString() : null);
        afterState.put("academicTerm", term);
        afterState.put("startDate", req != null && req.getStartDate() != null ? req.getStartDate().toString() : null);
        afterState.put("endDate", req != null && req.getEndDate() != null ? req.getEndDate().toString() : null);
        afterState.put("status", "QUEUED");

        recordDurably("CREATE_SCHEDULE", "ExamSchedule#" + term, null, afterState);
    }

    @AfterReturning(
            pointcut = "execution(* com.ess.modules.admin.service.SystemAdminService.performDatabaseBackup(..))",
            returning = "result"
    )
    public void auditDatabaseBackup(Object result) {
        Map<String, Object> afterState = new LinkedHashMap<>();
        afterState.put("summary", result != null ? result.toString() : "OK");
        recordDurably("SYSTEM_BACKUP", "Database#ESS", null, afterState);
    }

    @AfterReturning("execution(* com.ess.modules.admin.service.SystemAdminService.performDatabaseRestore(..)) && args(backupFilePath)")
    public void auditDatabaseRestore(String backupFilePath) {
        Map<String, Object> afterState = new LinkedHashMap<>();
        afterState.put("backupFilePath", backupFilePath);
        afterState.put("status", "RESTORED");
        recordDurably("SYSTEM_RESTORE", "Database#ESS", null, afterState);
    }

    @Around("execution(* com.ess.modules.admin.service.SystemAdminService.setMaintenanceMode(..)) && args(enabled)")
    public Object auditMaintenanceMode(ProceedingJoinPoint pjp, boolean enabled) throws Throwable {
        boolean previous = false;
        if (pjp.getTarget() instanceof SystemAdminService adminService) {
            previous = adminService.isMaintenanceMode();
        }

        Object result = pjp.proceed();

        Map<String, Object> beforeState = Map.of("maintenanceMode", previous);
        Map<String, Object> afterState = Map.of("maintenanceMode", enabled);
        recordDurably("MAINTENANCE_MODE", "System#MaintenanceMode", beforeState, afterState);
        return result;
    }

    public int getPendingAuditCount() {
        return pendingAudits.size();
    }

    @Scheduled(fixedDelayString = "${app.audit.retry-interval-ms:30000}")
    public int flushPendingAudits() {
        synchronized (flushLock) {
            int flushed = 0;
            int limit = pendingAudits.size();
            for (int i = 0; i < limit; i++) {
                PendingAuditRecord record = pendingAudits.poll();
                if (record == null) {
                    break;
                }
                try {
                    auditLogService.recordAuditEntry(
                            record.userId(),
                            record.action(),
                            record.targetEntity(),
                            record.beforeJson(),
                            record.afterJson(),
                            record.ipAddress()
                    );
                    flushed++;
                } catch (Exception ex) {
                    PendingAuditRecord retried = record.withIncrementedFailure();
                    if (retried.failedFlushCount() < MAX_FLUSH_RETRIES) {
                        pendingAudits.offer(retried);
                        log.error("Chưa thể ghi bù Audit Log (lần {}/{}, action={}, target={}): {}",
                                retried.failedFlushCount(), MAX_FLUSH_RETRIES, record.action(),
                                record.targetEntity(), ex.getMessage());
                    } else {
                        log.error("Bỏ qua bản ghi Audit Log lỗi kéo dài sau {} lần ghi bù (action={}, target={}, after={}): {}",
                                MAX_FLUSH_RETRIES, record.action(), record.targetEntity(),
                                record.afterJson(), ex.getMessage());
                    }
                }
            }
            return flushed;
        }
    }

    private void recordDurably(String action, String targetEntity, Object beforeState, Object afterState) {
        if (!pendingAudits.isEmpty()) {
            flushPendingAudits();
        }

        Exception lastError = null;
        for (int attempt = 1; attempt <= MAX_IMMEDIATE_ATTEMPTS; attempt++) {
            try {
                auditLogService.recordDiffAudit(action, targetEntity, beforeState, afterState);
                return;
            } catch (Exception ex) {
                lastError = ex;
                log.warn("Thử ghi Audit Log lần {}/{} thất bại cho thao tác {} ({}): {}",
                        attempt, MAX_IMMEDIATE_ATTEMPTS, action, targetEntity, ex.getMessage());
            }
        }

        bufferPendingAudit(action, targetEntity, beforeState, afterState, lastError);
    }

    private void bufferPendingAudit(
            String action,
            String targetEntity,
            Object beforeState,
            Object afterState,
            Exception cause
    ) {
        try {
            AuditDiffPayload diff = auditLogService.buildDiffJson(beforeState, afterState);
            String beforeJson = diff != null ? diff.beforeStateJson() : null;
            String afterJson = diff != null ? diff.afterStateJson() : null;
            String clientIp = auditLogService.extractClientIp(resolveCurrentHttpRequest());
            Long userId = resolveUserIdQuietly();

            if (pendingAudits.size() >= MAX_PENDING_QUEUE_SIZE) {
                pendingAudits.poll();
            }
            pendingAudits.offer(new PendingAuditRecord(
                    userId,
                    action,
                    targetEntity,
                    beforeJson,
                    afterJson,
                    clientIp != null ? clientIp : "SYSTEM",
                    0
            ));
            log.error("Đã đưa bản ghi Audit Log vào hàng đợi ghi bù (action={}, target={}, pending={}): {}",
                    action, targetEntity, pendingAudits.size(), cause != null ? cause.getMessage() : "unknown");
        } catch (Exception bufferEx) {
            log.error("Lỗi nghiêm trọng khi đưa Audit Log vào hàng đợi ghi bù (action={}, target={}): {}",
                    action, targetEntity, bufferEx.getMessage());
        }
    }

    private Long resolveUserIdQuietly() {
        try {
            Long id = auditLogService.resolveCurrentUserId();
            return id != null ? id : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private HttpServletRequest resolveCurrentHttpRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            return servletAttrs.getRequest();
        }
        return null;
    }

}
