package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ScheduleLifecycleRevalidationRegressionTest {

    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ScheduleUnlockRequestRepository requests = mock(ScheduleUnlockRequestRepository.class);
    private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
    private final EmailNotificationService notification = mock(EmailNotificationService.class);
    private final ScheduleLifecycleService service = new ScheduleLifecycleService(schedules, requests, audit);

    ScheduleLifecycleRevalidationRegressionTest() {
        service.setEmailNotificationService(notification);
    }

    @Test
    void staleUnlockApprovalDoesNotWriteScheduleOrRequestOrAudit() {
        var request = pending();
        var draft = schedule("DRAFT", false);
        when(requests.findByIdForUpdate(9L)).thenReturn(Optional.of(request));
        when(requests.save(any(ScheduleUnlockRequest.class))).thenAnswer(call -> call.getArgument(0));
        // Dev used this unlocked read; both mocks represent a current draft.
        when(schedules.findById(7L)).thenReturn(Optional.of(draft));
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(draft));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.reviewUnlockRequest(9L, "APPROVE", "obsolete", "qa-admin")).getCode());
        verify(schedules).findByIdForUpdate(7L);
        verify(schedules, never()).save(any());
        verify(requests, never()).save(any());
        verifyNoInteractions(audit, notification);
        assertEquals("PENDING", request.getStatus());
        assertNull(request.getReviewedAt());
        assertEquals("DRAFT", draft.getStatus());
    }

    @Test
    void lockedScheduleCanStillBeApprovedUsingExistingReviewContract() {
        var request = pending();
        var published = schedule("PUBLISHED", true);
        when(requests.findByIdForUpdate(9L)).thenReturn(Optional.of(request));
        when(requests.save(any(ScheduleUnlockRequest.class))).thenAnswer(call -> call.getArgument(0));
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(published));

        assertEquals("APPROVED", service.reviewUnlockRequest(9L, "APPROVE", "valid", "qa-admin").getStatus());
        assertEquals("DRAFT", published.getStatus());
        assertFalse(published.isLocked());
        verify(schedules).save(published);
        verify(audit).record(eq("APPROVE_UNLOCK_SCHEDULE"), eq("ExamSchedule#7"),
                anyString(), anyString());
        verifyNoInteractions(notification);
    }

    @Test
    void publishKeepsOutboxInvocationAndWritesSuccessAuditInsideTransaction() {
        var approved = schedule("APPROVED", false);
        when(schedules.findById(7L)).thenReturn(Optional.of(approved));
        when(schedules.lockPublicationState(7L)).thenReturn(Optional.of(
                SchedulePublicationTermGuardTest.state(7L, null, approved.getStatus())));
        when(schedules.save(any(ExamSchedule.class))).thenAnswer(call -> call.getArgument(0));

        initializeSynchronization();
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(
                org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        try {
            assertEquals("PUBLISHED", service.publishSchedule(7L, "qa-admin").getStatus());
            verify(notification).sendPublicationNotification(7L);
            verify(audit).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#7"),
                    anyString(), anyString());
            TransactionSynchronizationUtils.triggerAfterCommit();
            verifyNoMoreInteractions(audit);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void submitUsesTheJoinedWriterWithoutDeferringAnAuditCallback() {
        var draft = schedule("DRAFT", false);
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(draft));
        when(schedules.save(any(ExamSchedule.class))).thenAnswer(call -> call.getArgument(0));

        initializeSynchronization();
        try {
            assertEquals("PENDING_APPROVAL", service.submitForApproval(7L, "qa-officer").getStatus());
            verify(audit).record(eq("SUBMIT_APPROVAL"), eq("ExamSchedule#7"), anyString(), anyString());
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            verifyNoMoreInteractions(audit);
            verifyNoInteractions(notification);
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void approveRechecksHcAfterLockAndDoesNotWriteWhenDataChanged() {
        var pending = schedule("PENDING_APPROVAL", false);
        when(schedules.findByIdForUpdate(7L)).thenReturn(Optional.of(pending));
        var checks = spy(service);
        doThrow(new BusinessException(409, "[HC-07] changed department"))
                .when(checks).validateForReview(pending);

        assertEquals(409, assertThrows(BusinessException.class,
                () -> checks.approveSchedule(7L, "qa-admin")).getCode());
        var ordered = inOrder(schedules, checks);
        ordered.verify(schedules).findByIdForUpdate(7L);
        ordered.verify(checks).validateForReview(pending);
        assertEquals("PENDING_APPROVAL", pending.getStatus());
        assertNull(pending.getApprovedBy());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, notification);
    }

    private static void initializeSynchronization() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private static ExamSchedule schedule(String status, boolean locked) {
        return ExamSchedule.builder().id(7L).status(status).isLocked(locked).build();
    }

    private static ScheduleUnlockRequest pending() {
        return ScheduleUnlockRequest.builder().id(9L).scheduleId(7L).status("PENDING").build();
    }
}

