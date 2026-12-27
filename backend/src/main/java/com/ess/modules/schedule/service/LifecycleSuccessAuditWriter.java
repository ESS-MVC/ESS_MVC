package com.ess.modules.schedule.service;

import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/** Writes lifecycle and schedule mutation success records, in the same transaction as their business changes. */
@Service
@RequiredArgsConstructor
public class LifecycleSuccessAuditWriter {
    private final AuditLogRepository entries;
    private final AuditLogService auditContext;

    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void record(String action, String targetEntity, String beforeJson, String afterJson) {
        var attrs = RequestContextHolder.getRequestAttributes();
        var request = attrs instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
        entries.save(AuditLog.builder()
                .userId(auditContext.resolveCurrentUserId())
                .action(action)
                .targetEntity(targetEntity)
                .beforeStateJson(beforeJson)
                .afterStateJson(afterJson)
                .ipAddress(auditContext.extractClientIp(request))
                .createdAt(LocalDateTime.now())
                .build());
    }

    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void recordDiff(String action, String targetEntity, Object before, Object after) {
        var diff = auditContext.buildDiffJson(before, after);
        record(action, targetEntity, diff.beforeStateJson(), diff.afterStateJson());
    }

}

