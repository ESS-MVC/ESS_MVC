package com.ess.modules.admin.service;

import com.ess.common.dto.PageResponse;
import com.ess.modules.admin.dto.AuditDiffPayload;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

public interface AuditLogService {

    List<AuditLogDTO> getAuditLogs(AuditFilterDTO filter);

    PageResponse<AuditLogDTO> searchAuditLogs(AuditFilterDTO filter, int page, int size);

    void recordAuditEntry(
            Long userId,
            String action,
            String targetEntity,
            String beforeJson,
            String afterJson,
            String ipAddress
    );

    AuditLogDTO recordDiffAudit(String action, String targetEntity, Object beforeState, Object afterState);

    AuditDiffPayload buildDiffJson(Object beforeState, Object afterState);

    String extractClientIp(HttpServletRequest request);

    default Long resolveCurrentUserId() {
        return 0L;
    }
}
