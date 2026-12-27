package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CampusLegacyPromotionGuardTest {
    @Test void wiredRuntimeRejectsLegacyDraftPendingAndApprovedBeforeReadingOrWritingSessions() {
        var sessions=mock(ExamSessionRepository.class);
        var checks=new SchedulePublicationChecks(sessions,null,null,null,null,null,null);
        var guard=mock(SectionMutationGuard.class);
        ReflectionTestUtils.setField(checks,"sectionMutation",guard);
        for (String status:java.util.List.of("DRAFT","PENDING_APPROVAL","APPROVED")) {
            var old=ExamSchedule.builder().id(10L).policyVersion(1).status(status).build();
            assertEquals(409,assertThrows(BusinessException.class,()->checks.requirePublishable(10L,old)).getCode());
            assertEquals(status,old.getStatus());
        }
        verifyNoInteractions(sessions);
    }
}
