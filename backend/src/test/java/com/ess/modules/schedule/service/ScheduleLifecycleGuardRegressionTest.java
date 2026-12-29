package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleLifecycleGuardRegressionTest {
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ScheduleUnlockRequestRepository requests = mock(ScheduleUnlockRequestRepository.class);
    private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
    private final EmailNotificationService outbox = mock(EmailNotificationService.class);
    private final ScheduleLifecycleService service = new ScheduleLifecycleService(schedules, requests, audit);

    ScheduleLifecycleGuardRegressionTest() {
        service.setEmailNotificationService(outbox);
    }

    @Test
    void publishedLockedScheduleCannotBeResubmittedForApproval() {
        var schedule = ExamSchedule.builder().id(41L).status("PUBLISHED").isLocked(true).build();
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(schedule));

        var denied = assertThrows(BusinessException.class,
                () -> service.submitForApproval(41L, "synthetic-officer"));

        assertEquals(400, denied.getCode());
        assertEquals("PUBLISHED", schedule.getStatus());
        assertTrue(schedule.isLocked());
        verify(schedules, never()).save(any());
        verifyNoInteractions(requests, audit, outbox);
    }

    @Test
    void unlockedDraftDoesNotNeedAnEmergencyUnlockRequest() {
        var schedule = ExamSchedule.builder().id(41L).status("DRAFT").isLocked(false).build();
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(schedule));

        var denied = assertThrows(BusinessException.class,
                () -> service.createUnlockRequest(41L, "synthetic-officer", "synthetic reason"));

        assertEquals(400, denied.getCode());
        assertEquals("DRAFT", schedule.getStatus());
        assertFalse(schedule.isLocked());
        verify(schedules, never()).save(any());
        verifyNoInteractions(requests, audit, outbox);
    }

    @Test
    void retryingAnAlreadyReviewedUnlockDoesNotWriteOrAuditAgain() {
        var reviewedAt = LocalDateTime.of(2027, 1, 12, 10, 0);
        var reviewed = ScheduleUnlockRequest.builder().id(83L).scheduleId(41L)
                .status("APPROVED").reviewedBy("synthetic-admin")
                .reviewNote("original decision").reviewedAt(reviewedAt).build();
        when(requests.findByIdForUpdate(83L)).thenReturn(Optional.of(reviewed));

        var denied = assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(83L, "APPROVE", "duplicate", "other-admin"));

        assertEquals(400, denied.getCode());
        assertEquals("APPROVED", reviewed.getStatus());
        assertEquals("synthetic-admin", reviewed.getReviewedBy());
        assertEquals("original decision", reviewed.getReviewNote());
        assertEquals(reviewedAt, reviewed.getReviewedAt());
        verify(requests, never()).save(any());
        verifyNoInteractions(schedules, audit, outbox);
    }
    @Test
    void unknownVersionCannotReturnApprovedScheduleToDraftOrSubmitForApproval() {
        var schedule = ExamSchedule.builder().id(41L).status("APPROVED").policyVersion(4).isLocked(false)
                .approvedBy("synthetic-admin").approvedAt(LocalDateTime.of(2027, 1, 12, 10, 0)).build();
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(schedule));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.returnToDraft(41L, "synthetic reason", "synthetic-admin")).getCode());
        assertEquals("APPROVED", schedule.getStatus());
        assertEquals("synthetic-admin", schedule.getApprovedBy());
        assertEquals(LocalDateTime.of(2027, 1, 12, 10, 0), schedule.getApprovedAt());
        schedule.setStatus("DRAFT");
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.submitForApproval(41L, "synthetic-officer")).getCode());
        assertEquals("DRAFT", schedule.getStatus());
        assertFalse(schedule.isLocked());
        verify(schedules, never()).save(any());
        verifyNoInteractions(requests, audit, outbox);
    }

    @Test
    void unknownVersionCannotStartOrApproveEmergencyUnlock() {
        var schedule = ExamSchedule.builder().id(41L).status("PUBLISHED").policyVersion(4).isLocked(true).build();
        var pending = ScheduleUnlockRequest.builder().id(83L).scheduleId(41L).status("PENDING").build();
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(schedule));
        when(requests.findByIdForUpdate(83L)).thenReturn(Optional.of(pending));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.createUnlockRequest(41L, "synthetic-officer", "synthetic reason")).getCode());
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(83L, "APPROVE", "synthetic reason", "synthetic-admin")).getCode());
        assertEquals("PUBLISHED", schedule.getStatus());
        assertTrue(schedule.isLocked());
        assertEquals("PENDING", pending.getStatus());
        assertNull(pending.getReviewedBy());
        assertNull(pending.getReviewedAt());
        verify(schedules, never()).save(any());
        verify(requests, never()).save(any());
        verifyNoInteractions(audit, outbox);
    }
}
