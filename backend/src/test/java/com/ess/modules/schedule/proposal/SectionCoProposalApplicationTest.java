package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SectionCoProposalApplicationTest {
    private final SectionMutationGuard guard=mock(SectionMutationGuard.class);
    private final InvigilatorRepository repo=mock(InvigilatorRepository.class);
    private final ReplacementCandidateService availability=mock(ReplacementCandidateService.class);
    private final SectionCoProposalApplication application=new SectionCoProposalApplication(guard,repo,availability);
    private final Invigilator direct=Invigilator.builder().id(1L).departmentId(30L).isActive(true).build();
    private final Invigilator prior=Invigilator.builder().id(2L).departmentId(30L).isActive(true).build();
    private final Invigilator nominee=Invigilator.builder().id(3L).departmentId(30L).isActive(true).build();
    private ExamSession session() {
        var s=ExamSession.builder().examSchedule(ExamSchedule.builder().status("DRAFT").policyVersion(2).build())
                .directTeacherIdSnapshot(1L).invigilators(new ArrayList<>(List.of(direct,prior))).build();
        when(repo.findByIdForUpdate(3L)).thenReturn(Optional.of(nominee));
        when(availability.isEligibleForSession(nominee,s,prior)).thenReturn(true);
        return s;
    }
    @Test void sharedGuardMustAcceptBeforeRosterChanges() {
        var s=session();
        when(guard.validateReplacement(s,List.of(direct,nominee))).thenAnswer(invocation->{
            assertEquals(List.of(direct,prior),s.getInvigilators());return 1L;
        });
        application.applyLocked(s,1L,3L);
        assertEquals(List.of(direct,nominee),s.getInvigilators());
        assertEquals(1L,s.getDirectTeacherIdSnapshot());
        assertEquals("ADJUSTED",s.getStatus());
    }
    @Test void authoritativeConflictLeavesRosterIntact() {
        var s=session();
        when(guard.validateReplacement(s,List.of(direct,nominee))).thenThrow(new BusinessException(409,"Time block"));
        assertThrows(BusinessException.class,()->application.applyLocked(s,1L,3L));
        assertEquals(List.of(direct,prior),s.getInvigilators());
    }
    @Test void directAnchorChangeRejectedBeforeMutation() {
        var s=session();when(guard.validateReplacement(s,List.of(direct,nominee))).thenReturn(3L);
        assertThrows(BusinessException.class,()->application.applyLocked(s,1L,3L));
        assertEquals(List.of(direct,prior),s.getInvigilators());
    }
    @Test void publishedAndWrongDirectSnapshotRejected() {
        var s=session();s.getExamSchedule().setStatus("PUBLISHED");
        assertThrows(BusinessException.class,()->application.applyLocked(s,1L,3L));
        s.getExamSchedule().setStatus("DRAFT");s.setDirectTeacherIdSnapshot(2L);
        assertThrows(BusinessException.class,()->application.applyLocked(s,1L,3L));
        verifyNoInteractions(guard,repo);
    }
}
