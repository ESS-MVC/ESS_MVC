package com.ess.modules.section;

import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.service.AuditLogService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class CourseSectionAudit {
    private final AuditLogService auditService;
    private final AuditLogRepository repository;
    public CourseSectionAudit(AuditLogService auditService, AuditLogRepository repository) {
        this.auditService=auditService; this.repository=repository;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void record(String action,String target,Object before,Object after) {
        var diff=auditService.buildDiffJson(before,after);
        var current=RequestContextHolder.getRequestAttributes();
        var request=current instanceof ServletRequestAttributes attrs ? attrs.getRequest() : null;
        // Same transaction as source mutation; do not call existing REQUIRES_NEW audit APIs.
        repository.save(AuditLog.builder().userId(auditService.resolveCurrentUserId()).action(action)
            .targetEntity(target).beforeStateJson(diff.beforeStateJson()).afterStateJson(diff.afterStateJson())
            .ipAddress(auditService.extractClientIp(request)).build());
    }
}
