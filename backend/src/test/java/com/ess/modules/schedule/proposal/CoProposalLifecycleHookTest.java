package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoProposalLifecycleHookTest {
    private final ScheduleTimeBlockService timeBlocks=mock(ScheduleTimeBlockService.class);
    private final ExamScheduleRepository schedules=mock(ExamScheduleRepository.class);
    private final ExamSessionRepository sessions=mock(ExamSessionRepository.class);
    private final CoInvigilationProposalRepository proposals=mock(CoInvigilationProposalRepository.class);
    private final CoInvigilationProposalService workflow=mock(CoInvigilationProposalService.class);
    private final CoProposalLifecycleHook hook=new CoProposalLifecycleHook(timeBlocks,schedules,sessions,proposals,workflow);
    private void state(String status,int locked) {
        var state=mock(ExamScheduleRepository.PublicationState.class);
        when(state.getStatus()).thenReturn(status);
        when(state.getLockedFlag()).thenReturn(locked);
        when(schedules.lockPublicationState(7L)).thenReturn(Optional.of(state));
    }
    private ExamSession child(long id,long scheduleId) {
        var child=ExamSession.builder().id(id)
                .examSchedule(ExamSchedule.builder().id(scheduleId).status("DRAFT").isLocked(false).build()).build();
        when(sessions.findByIdForUpdate(id)).thenReturn(Optional.of(child));return child;
    }
    @Test void authorizedDraftDeleteAcquiresGateThenParentThenChildThenCleanup() {
        state("DRAFT",0);var child=child(5,7);
        hook.lockBeforeReads();assertSame(child,hook.beforeDeleteLockedSession(7L,5L));
        var order=inOrder(timeBlocks,schedules,sessions,workflow);
        order.verify(timeBlocks).lockForMutation();order.verify(schedules).lockPublicationState(7L);
        order.verify(sessions).findByIdForUpdate(5L);order.verify(workflow).beforeDeleteLockedDraftSession(child);
    }
    @Test void publishedAndLockedNeverCleanProposalRows() {
        state("PUBLISHED",0);
        assertThrows(BusinessException.class,()->hook.beforeDeleteLockedSession(7L,5L));
        state("DRAFT",1);
        assertThrows(BusinessException.class,()->hook.beforeCloseLockedDraft(7L,"ARCHIVED"));
        verifyNoInteractions(sessions,proposals,workflow);
    }
    @Test void wrongParentRejectsBeforeCleanup() {
        state("DRAFT",0);child(5,9);
        assertThrows(BusinessException.class,()->hook.beforeDeleteLockedSession(7L,5L));
        verifyNoInteractions(workflow);
    }
    @Test void archiveMarksOpenChildrenStaleInIdOrderWithoutDeletingHistoricalRows() {
        state("DRAFT",0);var first=child(5,7);var second=child(8,7);
        when(proposals.findOpenSessionIdsBySchedule(7L)).thenReturn(List.of(8L,5L,8L));
        hook.beforeCloseLockedDraft(7L,"ARCHIVED");
        var order=inOrder(sessions,workflow);
        order.verify(sessions).findByIdForUpdate(5L);order.verify(workflow).beforeCloseLockedDraftSession(first,"ARCHIVED");
        order.verify(sessions).findByIdForUpdate(8L);order.verify(workflow).beforeCloseLockedDraftSession(second,"ARCHIVED");
        verify(workflow,never()).beforeDeleteLockedDraftSession(any());
    }
}
