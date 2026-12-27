package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.entity.SolverJob;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleLifecycleFlowRegressionTest {
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ScheduleUnlockRequestRepository requests = mock(ScheduleUnlockRequestRepository.class);
    private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
    private final EmailNotificationService outbox = mock(EmailNotificationService.class);
    private final ScheduleLifecycleService service = new ScheduleLifecycleService(schedules, requests, audit);

    ScheduleLifecycleFlowRegressionTest() {
        service.setEmailNotificationService(outbox);
    }

    @Test
    void officerCreatesOnePendingRequestForPublishedScheduleWithReasonAndRequester() {
        var schedule = ExamSchedule.builder().id(41L).academicTerm("TERM-FIXTURE")
                .status("PUBLISHED").isLocked(true).build();
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(schedule));
        when(requests.findByStatusOrderByCreatedAtDesc("PENDING")).thenReturn(List.of(
                ScheduleUnlockRequest.builder().id(64L).scheduleId(99L).status("PENDING").build()));
        var saved = org.mockito.ArgumentCaptor.forClass(ScheduleUnlockRequest.class);
        when(requests.save(any(ScheduleUnlockRequest.class))).thenAnswer(call -> {
            var request = call.<ScheduleUnlockRequest>getArgument(0);
            request.setId(83L);
            return request;
        });

        var result = service.createUnlockRequest(41L, "synthetic-officer", "  update room availability  ");

        verify(requests, times(1)).save(saved.capture());
        assertEquals(41L, saved.getValue().getScheduleId());
        assertEquals("TERM-FIXTURE", saved.getValue().getAcademicTerm());
        assertEquals("synthetic-officer", saved.getValue().getRequestedBy());
        assertEquals("update room availability", saved.getValue().getReason());
        assertEquals("PENDING", saved.getValue().getStatus());
        assertNotNull(saved.getValue().getCreatedAt());
        assertEquals(83L, result.getId());
        assertEquals("synthetic-officer", result.getRequestedBy());
        assertEquals("update room availability", result.getReason());
        assertEquals("PENDING", result.getStatus());
        assertTrue(schedule.isLocked(), "Requesting unlock must not itself unlock the schedule");
        verify(schedules, never()).save(any());
        verify(audit, times(1)).record(eq("REQUEST_UNLOCK_SCHEDULE"), eq("ExamSchedule#41"),
                isNull(), contains("\"unlockRequestId\":83"));
        verifyNoInteractions(outbox);
    }

    @Test
    void existingPendingRequestForTheSameSchedulePreventsDuplicateAndAudit() {
        when(schedules.findByIdForUpdate(41L)).thenReturn(Optional.of(
                ExamSchedule.builder().id(41L).status("PUBLISHED").isLocked(true).build()));
        when(requests.findByStatusOrderByCreatedAtDesc("PENDING")).thenReturn(List.of(
                ScheduleUnlockRequest.builder().id(83L).scheduleId(41L).status("PENDING").build()));

        var denied = assertThrows(BusinessException.class,
                () -> service.createUnlockRequest(41L, "synthetic-officer", "update room availability"));

        assertEquals(409, denied.getCode());
        verify(requests, never()).save(any());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, outbox);
    }

    @Test
    void listReturnsRequestedStatusOrAllIncludingPersistedReason() {
        var reportedAt = LocalDateTime.of(2027, 1, 12, 10, 30);
        var pending = ScheduleUnlockRequest.builder().id(83L).scheduleId(41L).status("PENDING")
                .requestedBy("synthetic-officer").reason("update room availability").createdAt(reportedAt).build();
        var rejected = ScheduleUnlockRequest.builder().id(84L).scheduleId(42L).status("REJECTED")
                .requestedBy("synthetic-officer").reason("recheck room layout").build();
        when(requests.findByStatusOrderByCreatedAtDesc("PENDING")).thenReturn(List.of(pending));
        when(requests.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(pending, rejected));

        var filtered = service.listUnlockRequests("pending");
        var all = service.listUnlockRequests("ALL");

        assertEquals(List.of(83L), filtered.stream().map(it -> it.getId()).toList());
        assertEquals("update room availability", filtered.getFirst().getReason());
        assertEquals("2027-01-12T10:30:00", filtered.getFirst().getCreatedAt());
        assertEquals(List.of("PENDING", "REJECTED"), all.stream().map(it -> it.getStatus()).toList());
        verify(requests, never()).save(any());
        verifyNoInteractions(schedules, audit, outbox);
    }

    @Test
    void rejectedUnlockRecordsReviewerAndAuditWithoutWritingSchedule() {
        var pending = ScheduleUnlockRequest.builder().id(83L).scheduleId(41L).status("PENDING").build();
        when(requests.findByIdForUpdate(83L)).thenReturn(Optional.of(pending));
        when(requests.save(pending)).thenReturn(pending);

        var dto = service.reviewUnlockRequest(83L, "REJECT", "no approved change", "synthetic-admin");

        assertEquals("REJECTED", dto.getStatus());
        assertEquals("synthetic-admin", pending.getReviewedBy());
        assertEquals("no approved change", pending.getReviewNote());
        assertNotNull(pending.getReviewedAt());
        verify(requests, times(1)).save(pending);
        verifyNoInteractions(schedules, outbox);
        verify(audit, times(1)).record(eq("REJECT_UNLOCK_SCHEDULE"), eq("ExamSchedule#41"),
                isNull(), contains("\"decision\":\"REJECT\""));
    }

    @Test
    void completedCandidateWithEligibleStudentAndValidSessionPublishesAndQueuesOnce() {
        var schedule = publishFixture("STUDENT-A");

        var published = service.publishSchedule(41L, "synthetic-admin");

        assertSame(schedule, published);
        assertEquals("PUBLISHED", published.getStatus());
        assertTrue(published.isLocked());
        assertEquals("first-approver", published.getApprovedBy(), "Publication must retain existing approval");
        assertEquals(LocalDateTime.of(2027, 1, 11, 10, 0), published.getApprovedAt());
        verify(schedules, times(1)).save(schedule);
        verify(outbox, times(1)).sendPublicationNotification(41L);
        verify(audit, times(1)).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#41"),
                contains("\"status\":\"APPROVED\""), contains("\"status\":\"PUBLISHED\""));
    }

    @Test
    void eligibleStudentMissingFromOtherwiseValidCandidateCannotBePublished() {
        var schedule = publishFixture("STUDENT-B");

        var denied = assertThrows(BusinessException.class, () -> service.publishSchedule(41L, "synthetic-admin"));

        assertEquals(409, denied.getCode());
        assertTrue(denied.getMessage().contains("IT-A"));
        assertEquals("APPROVED", schedule.getStatus());
        assertFalse(schedule.isLocked());
        verify(schedules, never()).save(any());
        verifyNoInteractions(audit, outbox);
    }

    private ExamSchedule publishFixture(String eligibleStudent) {
        String term = "TERM-FIXTURE";
        var lockedRead = SchedulePublicationTermGuardTest.state(41, term, "APPROVED");
        var schedule = ExamSchedule.builder().id(41L).academicTerm(term).status("APPROVED").isLocked(false)
                .requestedSubjectCodes("IT-A").approvedBy("first-approver")
                .approvedAt(LocalDateTime.of(2027, 1, 11, 10, 0)).build();
        when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(lockedRead));
        when(schedules.lockPublicationState(41L)).thenReturn(Optional.of(lockedRead));
        when(schedules.findById(41L)).thenReturn(Optional.of(schedule));
        when(schedules.save(schedule)).thenReturn(schedule);

        var sessionRepo = mock(ExamSessionRepository.class);
        var jobRepo = mock(SolverJobRepository.class);
        var busyRepo = mock(LecturerBusyTimeRepository.class);
        var enrollmentRepo = mock(StudentEnrollmentRepository.class);
        service.setExamSessionRepository(sessionRepo);
        service.setSolverJobRepository(jobRepo);
        service.setHardConstraintValidator(new HardConstraintValidator());
        service.setLecturerBusyTimeRepository(busyRepo);
        service.setStudentEnrollmentRepository(enrollmentRepo);

        var day = LocalDate.of(2027, 1, 15);
        var subject = Subject.builder().id(46L).subjectCode("IT-A").subjectName("Synthetic theory")
                .faculty("Công nghệ thông tin").examFormat("ESSAY").build();
        var room = Room.builder().id(47L).roomCode("SYN-1").capacity(20).roomType("STANDARD").build();
        var proctors = List.of(
                Invigilator.builder().id(57L).facultyId(1L).departmentId(10L).isActive(true).maxDutySlots(3).build(),
                Invigilator.builder().id(58L).facultyId(1L).departmentId(20L).isActive(true).maxDutySlots(3).build());
        var session = ExamSession.builder().id(52L).examSchedule(schedule).subject(subject).room(room)
                .timeSlot(1).examDate(day).durationMinutes(60).invigilators(proctors)
                .registrations(List.of(StudentRegistration.builder().mssv("STUDENT-A").build())).build();
        when(sessionRepo.findByExamScheduleId(41L)).thenReturn(List.of(session));
        when(jobRepo.findAll()).thenReturn(List.of(
                SolverJob.builder().scheduleId(41L).status("COMPLETED").hardViolations(0).build()));
        when(busyRepo.findAll()).thenReturn(List.of(LecturerBusyTime.builder()
                .id(94L).teacherId(57L).busyDate(day).busySlot(2).reason("synthetic availability").build()));
        when(enrollmentRepo.findAll()).thenReturn(List.of(
                StudentEnrollment.builder().semesterId(term).subjectCode("IT-A")
                        .studentCode(eligibleStudent).isEligible(true).build()));
        return schedule;
    }
}
