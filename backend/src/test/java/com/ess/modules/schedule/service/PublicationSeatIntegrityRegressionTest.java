package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicationSeatIntegrityRegressionTest {
    private static final long SCHEDULE_ID = 60L;
    private static final String TERM = "SYN-SEATING-60";
    private static final LocalDate DATE = LocalDate.of(2027, 1, 4);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void publicationRejectsNormalizedDuplicateAcrossDistinctRoomsAndSlotsEvenWithoutEnrollments(boolean changeDay) {
        var placement = new Fixture(
                session("IT-A", "SV01", 1, DATE, 1, 8),
                session(" it-a ", " sv01 ", 2, changeDay ? DATE.plusDays(1) : DATE, 2, 8));
        placement.reject("Trùng phân công thí sinh: IT-A / SV01");
        verifyNoInteractions(placement.enrollments);
    }

    @Test
    void publicationRejectsCombinedPhysicalOverflowEvenWithoutConfiguredHardValidator() {
        var placement = new Fixture(
                session("IT-A", "SV01", 1, DATE, 1, 1),
                session("IT-B", "SV02", 1, DATE, 1, 1));
        placement.reject("[HC-03] Tổng thí sinh cùng ngày và ca tại phòng QA-1 vượt sức chứa (2/1 thí sinh).");
    }

    @Test
    void publicationRejectsOverCapacityWithinOneSessionEvenWithoutConfiguredHardValidator() {
        var exam = session("IT-A", "SV01", 1, DATE, 1, 1);
        exam.setRegistrations(List.of(StudentRegistration.builder().mssv("SV01").build(),
                StudentRegistration.builder().mssv("SV02").build()));
        var placement = new Fixture(exam);
        placement.reject("[HC-03] Phòng QA-1 vượt sức chứa (2/1 thí sinh).");
    }

    @Test
    void absenceOfMssvNeverCountsAsAnAssignedStudent() {
        var placement = new Fixture(session("IT-A", " ", 1, DATE, 1, 5));
        placement.reject("Ca thi có thí sinh thiếu MSSV.");
    }

    @Test
    void eligibleDuplicatesInInputDoNotOverstateDistinctMissingPairs() {
        var placement = new Fixture(session("IT-A", "SV01", 1, DATE, 1, 2));
        when(placement.enrollments.findAll()).thenReturn(List.of(
                eligible("IT-A", "SV01"), eligible("IT-A", "SV02"), eligible(" it-a ", " sv02 ")));
        placement.reject("Không thể công bố lịch thi do thiếu 1 môn ([IT-A]) với 1 lượt sinh viên đủ điều kiện chưa được xếp trong học kỳ "
                + TERM + ".");
    }

    @Test
    void validReuseOfStudentAndRoomAcrossDifferentSubjectsAndSlotsPublishesOnce() {
        var placement = new Fixture(
                session("IT-A", "SV01", 1, DATE, 1, 1),
                session("IT-B", "SV01", 1, DATE, 2, 1));
        when(placement.enrollments.findAll()).thenReturn(List.of(eligible("IT-A", "SV01"), eligible("IT-B", "SV01")));

        var published = placement.publish();

        assertEquals("PUBLISHED", published.getStatus());
        assertTrue(published.isLocked());
        verify(placement.schedules).save(placement.schedule);
        verify(placement.seating).ensureUniqueSbdsBeforeLock(SCHEDULE_ID);
        verify(placement.email).sendPublicationNotification(SCHEDULE_ID);
        verify(placement.audit).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#60"), anyString(), anyString());
    }

    private static StudentEnrollment eligible(String subject, String student) {
        return StudentEnrollment.builder().subjectCode(subject).studentCode(student)
                .semesterId(TERM).isEligible(true).build();
    }

    private static ExamSession session(String subject, String student, long roomId, LocalDate date, int slot, int capacity) {
        return ExamSession.builder().subject(Subject.builder().subjectCode(subject).build()).examDate(date).timeSlot(slot)
                .room(Room.builder().id(roomId).roomCode("QA-" + roomId).capacity(capacity).isActive(true).build())
                .registrations(List.of(StudentRegistration.builder().mssv(student).build())).build();
    }

    private static final class Fixture {
        private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
        private final StudentEnrollmentRepository enrollments = mock(StudentEnrollmentRepository.class);
        private final SeatingRollCallService seating = mock(SeatingRollCallService.class);
        private final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        private final EmailNotificationService email = mock(EmailNotificationService.class);
        private final ExamSchedule schedule = ExamSchedule.builder().id(SCHEDULE_ID).academicTerm(TERM)
                .startDate(DATE).endDate(DATE.plusDays(5)).status("APPROVED").build();
        private final ScheduleLifecycleService service = new ScheduleLifecycleService(schedules,
                mock(ScheduleUnlockRequestRepository.class), audit);

        Fixture(ExamSession... exams) {
            var state = mock(ExamScheduleRepository.PublicationState.class);
            when(state.getId()).thenReturn(SCHEDULE_ID);
            when(state.getAcademicTerm()).thenReturn(TERM);
            when(state.getStatus()).thenReturn("APPROVED");
            when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(state));
            when(schedules.lockPublicationState(SCHEDULE_ID)).thenReturn(Optional.of(state));
            when(schedules.findById(SCHEDULE_ID)).thenReturn(Optional.of(schedule));
            when(schedules.save(schedule)).thenReturn(schedule);
            when(sessions.findByExamScheduleId(SCHEDULE_ID)).thenReturn(List.of(exams));
            service.setExamSessionRepository(sessions);
            service.setStudentEnrollmentRepository(enrollments);
            service.setSeatingRollCallService(seating);
            service.setEmailNotificationService(email);
        }

        ExamSchedule publish() {
            return service.publishSchedule(SCHEDULE_ID, "synthetic-admin");
        }

        void reject(String diagnostic) {
            var denied = assertThrows(BusinessException.class, this::publish);
            assertEquals(409, denied.getCode());
            assertEquals(diagnostic, denied.getMessage());
            assertEquals("APPROVED", schedule.getStatus());
            assertFalse(schedule.isLocked());
            verify(schedules).lockPublicationState(SCHEDULE_ID);
            verify(schedules, never()).save(any());
            verifyNoInteractions(seating, audit, email);
        }
    }
}
