package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PublicationActiveResourceRegressionTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retiredAssignmentBlocksPublishWithoutSideEffectsAndNormalReactivationWorks(boolean retiredRoom) {
        var schedules = mock(ExamScheduleRepository.class);
        var requests = mock(ScheduleUnlockRequestRepository.class);
        var sessions = mock(ExamSessionRepository.class);
        var audit = mock(LifecycleSuccessAuditWriter.class);
        var seating = mock(SeatingRollCallService.class);
        var email = mock(EmailNotificationService.class);
        var service = new ScheduleLifecycleService(schedules, requests, audit);
        service.setExamSessionRepository(sessions);
        service.setSeatingRollCallService(seating);
        service.setEmailNotificationService(email);

        var approved = ExamSchedule.builder().id(7L).status("APPROVED").isLocked(false).build();
        var room = Room.builder().id(11L).roomCode("SYN-R01").isActive(!retiredRoom).build();
        var teacher = Invigilator.builder().id(12L).isActive(retiredRoom).build();
        var session = ExamSession.builder().id(21L).room(room).invigilators(List.of(teacher,
                Invigilator.builder().id(13L).isActive(true).build())).build();
        when(schedules.findById(7L)).thenReturn(Optional.of(approved));
        when(schedules.lockPublicationState(7L)).thenReturn(Optional.of(
                SchedulePublicationTermGuardTest.state(7L, null, approved.getStatus())));
        when(sessions.findByExamScheduleId(7L)).thenReturn(List.of(session));

        BusinessException refused = assertThrows(BusinessException.class,
                () -> service.publishSchedule(7L, "qa-admin"));
        assertEquals(409, refused.getCode());
        assertTrue(refused.getMessage().contains(retiredRoom ? "Phòng thi" : "giám thị"));
        assertEquals("APPROVED", approved.getStatus());
        assertFalse(approved.isLocked());
        verify(schedules, never()).save(any());
        verifyNoInteractions(seating, audit, email);

        room.setActive(true);
        teacher.setActive(true);
        when(schedules.save(approved)).thenReturn(approved);
        assertEquals("PUBLISHED", service.publishSchedule(7L, "qa-admin").getStatus());
        assertTrue(approved.isLocked());
        verify(seating).ensureUniqueSbdsBeforeLock(7L);
        verify(audit).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#7"), anyString(), anyString());
        verify(email).sendPublicationNotification(7L);
    }
}
