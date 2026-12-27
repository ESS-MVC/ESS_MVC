package com.ess.modules.admin.aspect;

import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import com.ess.modules.lecturer.service.WithdrawalApprovalService;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-51][ESS-230] AuditLogAspect AOP Hooks Unit Tests")
class AuditLogAspectTest {

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private ProceedingJoinPoint joinPoint;

    @InjectMocks
    private AuditLogAspect auditLogAspect;

    @Test
    void dragMoveDoesNotHaveAnOuterAuditWriterAlongsideItsTransaction() {
        assertTrue(java.util.Arrays.stream(AuditLogAspect.class.getDeclaredMethods())
                .map(m -> m.getAnnotation(org.aspectj.lang.annotation.Around.class))
                .filter(java.util.Objects::nonNull)
                .noneMatch(advice -> advice.value().contains(".moveSession(")));
    }

    @Test
    void officialSelectionHasNoIndependentOuterSuccessAudit() {
        for (var method : AuditLogAspect.class.getDeclaredMethods()) {
            var after = method.getAnnotation(org.aspectj.lang.annotation.AfterReturning.class);
            if (after != null) {
                assertFalse(after.value().contains(".selectOfficialSchedule("));
                assertFalse(after.pointcut().contains(".selectOfficialSchedule("));
            }
            var around = method.getAnnotation(org.aspectj.lang.annotation.Around.class);
            if (around != null) {
                assertFalse(around.value().contains(".selectOfficialSchedule("));
            }
        }
    }

    @Test
    @DisplayName("afterQueueAutoScheduling records CREATE_SCHEDULE audit entry")
    void afterQueueAutoScheduling_RecordsCreateScheduleAudit() {
        ScheduleRequestDTO req = new ScheduleRequestDTO();
        req.setAcademicTerm("HK1 2026-2027");
        req.setStartDate(LocalDate.of(2026, 12, 15));
        req.setEndDate(LocalDate.of(2026, 12, 30));

        auditLogAspect.auditCreateSchedule(req, "job-uuid-123");

        verify(auditLogService).recordDiffAudit(
                eq("CREATE_SCHEDULE"),
                eq("ExamSchedule#HK1 2026-2027"),
                eq(null),
                any(Map.class)
        );
    }

    @Test
    @DisplayName("Legacy withdrawal approval calls the canonical service once with the request ID, without a second audit")
    void aroundReviewWithdrawAndReassign_RecordsApproveWithdrawAuditWithInvigilatorDiff() {
        var approvals = mock(WithdrawalApprovalService.class);
        legacyWithdrawalProxy(approvals).reviewWithdrawAndReassign(501L, 2L);
        verify(approvals, times(1)).approve(501L, 2L, "exam_officer");
        verifyNoInteractions(auditLogService);
    }

    private InvigilatorDutyService legacyWithdrawalProxy(WithdrawalApprovalService approvals) {
        var facade = new InvigilatorDutyService(null, null, null, null, null, null, null, approvals, null);
        var factory = new AspectJProxyFactory(facade);
        factory.setProxyTargetClass(true);
        factory.addAspect(auditLogAspect);
        return factory.getProxy();
    }

    @Test
    @DisplayName("afterDatabaseBackup and afterDatabaseRestore record system admin audits")
    void afterDatabaseBackupAndRestore_RecordsSystemAuditEntries() {
        auditLogAspect.auditDatabaseBackup("Sao lưu CSDL thành công: backup_ess_20261216.sql");
        auditLogAspect.auditDatabaseRestore("/tmp/restore_test.sql");

        verify(auditLogService).recordDiffAudit(eq("SYSTEM_BACKUP"), eq("Database#ESS"), eq(null), any(Map.class));
        verify(auditLogService).recordDiffAudit(eq("SYSTEM_RESTORE"), eq("Database#ESS"), eq(null), any(Map.class));
    }

    @Test
    @DisplayName("aroundSetMaintenanceMode records MAINTENANCE_MODE before/after transition")
    @SuppressWarnings("unchecked")
    void aroundSetMaintenanceMode_RecordsMaintenanceStateTransition() throws Throwable {
        SystemAdminService target = new SystemAdminService();
        when(joinPoint.getTarget()).thenReturn(target);
        when(joinPoint.proceed()).thenAnswer(inv -> {
            target.setMaintenanceMode(true);
            return null;
        });

        auditLogAspect.auditMaintenanceMode(joinPoint, true);

        ArgumentCaptor<Map<String, Object>> beforeCap = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> afterCap = ArgumentCaptor.forClass(Map.class);
        verify(auditLogService).recordDiffAudit(
                eq("MAINTENANCE_MODE"),
                eq("System#MaintenanceMode"),
                beforeCap.capture(),
                afterCap.capture()
        );
        assertEquals(false, beforeCap.getValue().get("maintenanceMode"));
        assertEquals(true, afterCap.getValue().get("maintenanceMode"));
    }

    @Test
    @DisplayName("Remaining post-commit hooks keep retrying and buffering transient audit failures")
    void afterQueue_WhenAuditFailsStillBuffersAndDoesNotChangeBusinessResult() {
        doThrow(new RuntimeException("DB unavailable")).when(auditLogService)
                .recordDiffAudit(any(), any(), any(), any());

        assertDoesNotThrow(() -> auditLogAspect.auditCreateSchedule(null, "QA-AUDIT-FALLBACK"));

        verify(auditLogService, times(3)).recordDiffAudit(
                eq("CREATE_SCHEDULE"), eq("ExamSchedule#unknown"), isNull(), any(Map.class));
        assertEquals(1, auditLogAspect.getPendingAuditCount());
    }

    @Test
    @DisplayName("after hooks swallow audit exceptions safely without interrupting caller")
    void afterHooks_WhenAuditServiceThrows_DoNotPropagateException() {
        doThrow(new RuntimeException("audit failure")).when(auditLogService)
                .recordDiffAudit(any(), any(), any(), any());

        assertDoesNotThrow(() -> auditLogAspect.auditCreateSchedule(null, null));
        assertDoesNotThrow(() -> auditLogAspect.auditDatabaseBackup(null));
        assertDoesNotThrow(() -> auditLogAspect.auditDatabaseRestore("/tmp/test.sql"));
    }

    @Test
    @DisplayName("Legacy withdrawal approval propagates the canonical rejection and cannot emit a success audit")
    void aroundApproveWithdraw_WhenCaptureInvigilatorsThrowsLazyException_StillProceedsSafely() {
        var approvals = mock(WithdrawalApprovalService.class);
        var refusal = new IllegalStateException("synthetic refusal");
        doThrow(refusal).when(approvals).approve(501L, 2L, "exam_officer");
        var proxy = legacyWithdrawalProxy(approvals);
        assertSame(refusal, assertThrows(IllegalStateException.class,
                () -> proxy.reviewWithdrawAndReassign(501L, 2L)));
        verify(approvals, times(1)).approve(501L, 2L, "exam_officer");
        verifyNoInteractions(auditLogService);
    }
}
