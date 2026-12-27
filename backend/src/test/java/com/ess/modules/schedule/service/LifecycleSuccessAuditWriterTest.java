package com.ess.modules.schedule.service;

import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.service.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LifecycleSuccessAuditWriterTest {
    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final AuditLogService auditContext = mock(AuditLogService.class);
    private final LifecycleSuccessAuditWriter writer = new LifecycleSuccessAuditWriter(repository, auditContext);

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void writesRequestActorAndStatesThroughTheLifecycleRepository() {
        var request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(auditContext.resolveCurrentUserId()).thenReturn(123L);
        when(auditContext.extractClientIp(request)).thenReturn("127.0.0.1");

        writer.record("APPROVE_SCHEDULE", "ExamSchedule#21", "{\"status\":\"PENDING\"}", "{\"status\":\"APPROVED\"}");

        var captured = ArgumentCaptor.forClass(AuditLog.class);
        verify(repository).save(captured.capture());
        var entry = captured.getValue();
        assertEquals(123L, entry.getUserId());
        assertEquals("127.0.0.1", entry.getIpAddress());
        assertEquals("APPROVE_SCHEDULE", entry.getAction());
        assertEquals("ExamSchedule#21", entry.getTargetEntity());
        assertEquals("{\"status\":\"PENDING\"}", entry.getBeforeStateJson());
        assertEquals("{\"status\":\"APPROVED\"}", entry.getAfterStateJson());
        assertNotNull(entry.getCreatedAt());
    }

    @Test
    void leavesPersistenceFailuresVisibleWithNoServletRequest() {
        RequestContextHolder.resetRequestAttributes();
        IllegalStateException expected = new IllegalStateException("synthetic database writer failure");
        when(repository.save(any(AuditLog.class))).thenThrow(expected);

        var actual = assertThrows(IllegalStateException.class,
                () -> writer.record("APPROVE_UNLOCK_SCHEDULE", "ExamSchedule#21", null, "{}"));

        assertSame(expected, actual);
        verify(auditContext).extractClientIp(null);
    }
}
