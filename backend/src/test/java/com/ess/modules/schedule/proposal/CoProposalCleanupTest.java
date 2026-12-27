package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.student.service.StudentScheduleCache;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CoProposalCleanupTest {
    private final CoInvigilationProposalRepository proposals=mock(CoInvigilationProposalRepository.class);
    private final LifecycleSuccessAuditWriter audit=mock(LifecycleSuccessAuditWriter.class);
    @SuppressWarnings({"unchecked","rawtypes"})
    private final CoInvigilationProposalService workflow=new CoInvigilationProposalService(proposals,
            mock(ExamSessionRepository.class),mock(ExamScheduleRepository.class),mock(InvigilatorRepository.class),
            mock(UserRepository.class),mock(JdbcTemplate.class),mock(ScheduleTimeBlockService.class),audit,
            mock(StudentScheduleCache.class),mock(ObjectProvider.class));
    private ExamSession draft() {return ExamSession.builder().id(5L)
            .examSchedule(ExamSchedule.builder().id(7L).status("DRAFT").isLocked(false).build()).build();}
    private CoInvigilationProposal proposal(long id,CoInvigilationProposal.Status status) {
        return CoInvigilationProposal.builder().id(id).examSessionId(5L).requestedByInvigilatorId(1L)
                .proposedInvigilatorId(2L).status(status).reason("reason").build();
    }
    @Test void deleteDraftCancelsOpenAndAuditsEveryRemovedChildBeforeDelete() {
        var pending=proposal(1,CoInvigilationProposal.Status.PENDING_PEER);
        var applied=proposal(2,CoInvigilationProposal.Status.APPLIED);
        when(proposals.lockBySession(5L)).thenReturn(List.of(pending,applied));
        workflow.beforeDeleteLockedDraftSession(draft());
        assertEquals(CoInvigilationProposal.Status.CANCELLED,pending.getStatus());
        assertEquals(CoInvigilationProposal.Status.APPLIED,applied.getStatus());
        var order=inOrder(audit,proposals);
        order.verify(proposals).lockBySession(5L);
        order.verify(audit).recordDiff(eq("CO_PROPOSAL_CANCEL"),eq("co_invigilation_proposals#1"),any(),any());
        order.verify(audit).recordDiff(eq("CO_PROPOSAL_DRAFT_DELETE"),eq("co_invigilation_proposals#1"),any(),any());
        order.verify(proposals).delete(pending);
        order.verify(audit).recordDiff(eq("CO_PROPOSAL_DRAFT_DELETE"),eq("co_invigilation_proposals#2"),any(),any());
        order.verify(proposals).delete(applied);order.verify(proposals).flush();
    }
    @Test void archiveStalesPendingWithoutDeletingTerminalRows() {
        var pending=proposal(1,CoInvigilationProposal.Status.PENDING_OFFICER);
        var rejected=proposal(2,CoInvigilationProposal.Status.REJECTED);
        when(proposals.lockBySession(5L)).thenReturn(List.of(pending,rejected));
        workflow.beforeCloseLockedDraftSession(draft(),"ARCHIVED");
        assertEquals(CoInvigilationProposal.Status.STALE,pending.getStatus());
        assertEquals(CoInvigilationProposal.Status.REJECTED,rejected.getStatus());
        verify(proposals,never()).delete(any());
        verify(audit).recordDiff(eq("CO_PROPOSAL_STALE"),eq("co_invigilation_proposals#1"),any(),any());
    }
    @Test void protectedHistoryDoesNotReadOrDeleteProposalChildren() {
        var protectedSession=draft();protectedSession.getExamSchedule().setStatus("PUBLISHED");
        assertThrows(BusinessException.class,()->workflow.beforeDeleteLockedDraftSession(protectedSession));
        assertThrows(BusinessException.class,()->workflow.beforeCloseLockedDraftSession(protectedSession,"ARCHIVED"));
        verifyNoInteractions(proposals,audit);
    }
}
