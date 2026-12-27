package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository.PublicationState;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulePublicationTermGuardTest {
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
    private final EmailNotificationService notifications = mock(EmailNotificationService.class);
    private final ScheduleLifecycleService service = new ScheduleLifecycleService(
            schedules, mock(ScheduleUnlockRequestRepository.class), audit);

    SchedulePublicationTermGuardTest() {
        service.setEmailNotificationService(notifications);
    }

    @Test
    void locksNormalizedTermPeersInPkOrderAndUsesFreshPublishedState() {
        var target = state(9, " hk1_2027 ", "APPROVED");
        var peer = state(3, "HK1_2027", "APPROVED");
        var otherTerm = state(2, "HK2_2027", "PUBLISHED");
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(target, otherTerm, peer));
        when(schedules.lockPublicationState(3L)).thenReturn(Optional.of(state(3, "HK1_2027", "PUBLISHED")));
        when(schedules.lockPublicationState(9L)).thenReturn(Optional.of(target));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.publishSchedule(9L, "qa-admin")).getCode());
        var ordered = inOrder(schedules);
        ordered.verify(schedules).lockOfficialSelectionTermKeyspace();
        ordered.verify(schedules).lockPublicationState(3L);
        ordered.verify(schedules).lockPublicationState(9L);
        verify(schedules, never()).lockPublicationState(2L);
        verify(schedules, never()).findById(anyLong());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void keepsPriorBadStateResponseBeforeConflictWithAnotherSchedule() {
        var target = state(9, "TERM", "DRAFT");
        var published = state(3, "term", "PUBLISHED");
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(target, published));
        when(schedules.lockPublicationState(3L)).thenReturn(Optional.of(published));
        when(schedules.lockPublicationState(9L)).thenReturn(Optional.of(target));

        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.publishSchedule(9L, "qa-admin")).getCode());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void refusesChangedTargetTermInsteadOfLockingPeersOutOfOrder() {
        var target = state(9, "OLD_TERM", "APPROVED");
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(target));
        when(schedules.lockPublicationState(9L)).thenReturn(Optional.of(state(9, "NEW_TERM", "APPROVED")));

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.publishSchedule(9L, "qa-admin")).getCode());
        verify(schedules, never()).findById(anyLong());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void missingTargetOnLockReturnsNotFoundWithoutWrites() {
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(state(9, "TERM", "APPROVED")));
        when(schedules.lockPublicationState(9L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.publishSchedule(9L, "qa-admin"));
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void doesNotCountPublishedPeerMovedToOtherTermWhileWaiting() {
        var target = state(9, "TERM_A", "APPROVED");
        var peer = state(3, "TERM_A", "PUBLISHED");
        var approved = ExamSchedule.builder().id(9L).academicTerm("TERM_A").status("APPROVED").build();
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(target, peer));
        when(schedules.lockPublicationState(3L)).thenReturn(Optional.of(state(3, "TERM_B", "PUBLISHED")));
        when(schedules.lockPublicationState(9L)).thenReturn(Optional.of(target));
        when(schedules.findById(9L)).thenReturn(Optional.of(approved));
        when(schedules.save(approved)).thenReturn(approved);

        assertEquals("PUBLISHED", service.publishSchedule(9L, "qa-admin").getStatus());
        assertTrue(approved.isLocked());
        verify(notifications).sendPublicationNotification(9L);
    }

    @Test
    void rejectsJoinedReadCommittedBeforeAnyRepositoryOrExternalSideEffect() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);
        try {
            assertThrows(IllegalTransactionStateException.class, () -> service.publishSchedule(9L, "qa-admin"));
            verifyNoInteractions(schedules, audit, notifications);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    static PublicationState state(long id, String academicTerm, String status) {
        return new State(id, academicTerm, status);
    }

    private record State(Long id, String academicTerm, String status) implements PublicationState {
        @Override public Long getId() { return id; }
        @Override public String getAcademicTerm() { return academicTerm; }
        @Override public String getStatus() { return status; }
        @Override public Number getLockedFlag() { return "PUBLISHED".equals(status) || "LOCKED".equals(status) ? 1 : 0; }
    }
}
