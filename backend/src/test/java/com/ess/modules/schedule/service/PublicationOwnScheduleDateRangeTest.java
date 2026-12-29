package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.DemoHc07DepartmentCatalog;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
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

class PublicationOwnScheduleDateRangeTest {
    private static final LocalDate FIRST = LocalDate.of(2027, 1, 4);
    private static final LocalDate LAST = FIRST.plusDays(5);
    private static final long SCHEDULE_ID = 31L;
    private static final String TERM = "SYN-PUBLISH-HC09";

    @ParameterizedTest(name = "outside schedule: offset={0}")
    @CsvSource({"-1", "6"})
    void outsideKnownInclusiveDatesIsAHardConflictBeforeAnySideEffect(int offset) {
        var fixture = new Fixture(FIRST, LAST, FIRST.plusDays(offset));

        assertAll(
                () -> {
                    var conflict = assertThrows(BusinessException.class, fixture::publish);
                    assertEquals(409, conflict.getCode());
                    assertTrue(conflict.getMessage().contains("HC-09"));
                },
                () -> assertEquals("APPROVED", fixture.schedule.getStatus()),
                () -> assertFalse(fixture.schedule.isLocked()),
                () -> verify(fixture.schedules, never()).save(any()),
                () -> verifyNoInteractions(fixture.notifications, fixture.audit, fixture.seating));
        verify(fixture.schedules).lockPublicationState(SCHEDULE_ID);
    }

    @ParameterizedTest(name = "legal or legacy: start={0}, end={1}, offset={2}")
    @CsvSource({"true, true, 0", "true, true, 5", "false, true, 6", "true, false, -1"})
    void exactBoundsRemainValidAndMissingLegacyEitherBoundaryDoesNotChangePublication(
            boolean hasStart, boolean hasEnd, int offset) {
        var fixture = new Fixture(hasStart ? FIRST : null, hasEnd ? LAST : null, FIRST.plusDays(offset));
        var result = fixture.publish();

        assertEquals("PUBLISHED", result.getStatus());
        assertTrue(result.isLocked());
        verify(fixture.schedules).save(fixture.schedule);
        verify(fixture.notifications).sendPublicationNotification(SCHEDULE_ID);
        verify(fixture.seating).ensureUniqueSbdsBeforeLock(SCHEDULE_ID);
    }


    @ParameterizedTest(name = "configured placement: {0}")
    @CsvSource({
            "holiday,ngày nghỉ",
            "disabled,đang bị tắt",
            "short,chỉ có 60 phút",
            "outside,nằm ngoài khung thời gian thi đã cấu hình"
    })
    void invalidConfiguredPlacementNeverPublishesOrWritesSideEffects(String condition, String diagnostic) {
        var fixture = new Fixture(FIRST, LAST, FIRST);
        fixture.timeframe.setSlots(List.of(ExamSlotConfig.builder().slotNumber(1)
                .durationMinutes("short".equals(condition) ? 60 : 90)
                .enabled(!"disabled".equals(condition)).build()));
        if ("holiday".equals(condition)) {
            fixture.timeframe.setExcludedDates(Set.of(FIRST));
        }
        if ("outside".equals(condition)) {
            fixture.timeframe.setStartDate(FIRST.plusDays(1));
        }

        var conflict = assertThrows(BusinessException.class, fixture::publish);
        assertEquals(409, conflict.getCode());
        assertTrue(conflict.getMessage().contains("[HC-09]"));
        assertTrue(conflict.getMessage().contains(diagnostic), conflict.getMessage());
        assertEquals("APPROVED", fixture.schedule.getStatus());
        assertFalse(fixture.schedule.isLocked());
        verify(fixture.schedules, never()).save(any());
        verifyNoInteractions(fixture.notifications, fixture.audit, fixture.seating);
    }

    @Test
    void equalConfiguredDurationAndInclusiveDateContinueToPublish() {
        var fixture = new Fixture(FIRST, LAST, LAST);
        fixture.timeframe.setSlots(List.of(ExamSlotConfig.builder().slotNumber(1)
                .durationMinutes(90).enabled(true).build()));

        var result = fixture.publish();

        assertEquals("PUBLISHED", result.getStatus());
        assertTrue(result.isLocked());
        verify(fixture.seating).ensureUniqueSbdsBeforeLock(SCHEDULE_ID);
        verify(fixture.notifications).sendPublicationNotification(SCHEDULE_ID);
    }

    @Test
    void publishRejectsAnUnverifiedFacultyForEnglishOneBeforeAnySideEffect() {
        var fixture = new Fixture(FIRST, LAST, FIRST);
        fixture.exam.setSubject(Subject.builder().id(8L).subjectCode("SYN-PUBLISH-HC06")
                .subjectName("Tiếng Anh 1").examFormat("MULTIPLE_CHOICE").isGeneral(true).defaultDuration(90).build());
        var unverified = instructor(72);
        fixture.exam.setInvigilators(List.of(unverified));

        var denied = assertThrows(BusinessException.class, fixture::publish);
        assertEquals(409, denied.getCode());
        assertTrue(denied.getMessage().contains("[HC-06]"), denied.getMessage());
        assertTrue(denied.getMessage().contains("Chưa xác minh được Khoa"), denied.getMessage());
        assertEquals("APPROVED", fixture.schedule.getStatus());
        assertFalse(fixture.schedule.isLocked());
        verify(fixture.schedules, never()).save(any());
        verifyNoInteractions(fixture.notifications, fixture.audit, fixture.seating);

        unverified.setFacultyId(5L);
        assertEquals("PUBLISHED", fixture.publish().getStatus());
        verify(fixture.schedules).save(fixture.schedule);
        verify(fixture.audit).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#" + SCHEDULE_ID),
                anyString(), anyString());
    }

    @Test
    void publishRequiresTwoProctorsFromTheExplicitSubjectDepartmentBeforeAnySideEffect() {
        var fixture = new Fixture(FIRST, LAST, FIRST);
        fixture.timeframe.setSlots(List.of(ExamSlotConfig.builder().slotNumber(1)
                .durationMinutes(90).enabled(true).build()));
        fixture.exam.getRoom().setRoomType("LAB");
        fixture.exam.setSubject(Subject.builder().id(8L).subjectCode("DEMO-PUBLISH-HC07")
                .subjectName("Synthetic oral publication").faculty("CNTT").examFormat("ORAL")
                .defaultDuration(90).build());
        var proctors = List.of(instructor(71), instructor(72));
        proctors.forEach(proctor -> {
            proctor.setFacultyId(1L);
            proctor.setDepartmentId(88L);
        });
        fixture.exam.setInvigilators(proctors);

        var policy = new Hc07DepartmentPolicy();
        var validator = new HardConstraintValidator();
        validator.setHc07DepartmentPolicy(policy);
        fixture.service.setHardConstraintValidator(validator);
        var unmapped = assertThrows(BusinessException.class, fixture::publish);
        assertEquals(409, unmapped.getCode());
        assertTrue(unmapped.getMessage().contains("V32"), unmapped.getMessage());

        fixture.exam.getSubject().setResponsibleDepartmentId(77L);
        var wrong = assertThrows(BusinessException.class, fixture::publish);
        assertEquals(409, wrong.getCode());
        assertTrue(wrong.getMessage().contains("[HC-07]"), wrong.getMessage());
        assertTrue(wrong.getMessage().contains("cần cả hai"), wrong.getMessage());
        assertEquals("APPROVED", fixture.schedule.getStatus());
        assertFalse(fixture.schedule.isLocked());
        verify(fixture.schedules, never()).save(any());
        verifyNoInteractions(fixture.notifications, fixture.audit, fixture.seating);

        proctors.forEach(proctor -> proctor.setDepartmentId(77L));
        var published = fixture.publish();
        assertEquals("PUBLISHED", published.getStatus());
        assertTrue(published.isLocked());
        verify(fixture.schedules).save(fixture.schedule);
        verify(fixture.seating).ensureUniqueSbdsBeforeLock(SCHEDULE_ID);
        verify(fixture.notifications).sendPublicationNotification(SCHEDULE_ID);
        verify(fixture.audit).record(eq("PUBLISH_LOCK_SCHEDULE"), eq("ExamSchedule#" + SCHEDULE_ID),
                anyString(), anyString());
    }

    private static final class Fixture {
        final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
        final EmailNotificationService notifications = mock(EmailNotificationService.class);
        final LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        final SeatingRollCallService seating = mock(SeatingRollCallService.class);
        final ExamSchedule schedule;
        final ExamSession exam;
        private final ExamTimeframeConfig timeframe = ExamTimeframeConfig.builder()
                .startDate(FIRST).endDate(LAST).slots(List.of()).build();


        private final ScheduleLifecycleService service = new ScheduleLifecycleService(
                schedules, mock(ScheduleUnlockRequestRepository.class), audit);

        Fixture(LocalDate start, LocalDate end, LocalDate examDate) {
            schedule = ExamSchedule.builder().id(SCHEDULE_ID).academicTerm(TERM)
                    .startDate(start).endDate(end).status("APPROVED").build();

            var sessions = mock(ExamSessionRepository.class);
            service.setExamSessionRepository(sessions);
            service.setHardConstraintValidator(new HardConstraintValidator());
            if (start != null && end != null) {
    
                var timeframeRepository = mock(ExamTimeframeConfigRepository.class);
                when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(timeframe));
                service.setExamTimeframeConfigRepository(timeframeRepository);
            }
            service.setEmailNotificationService(notifications);
                service.setSeatingRollCallService(seating);

            var state = mock(ExamScheduleRepository.PublicationState.class);
            when(state.getId()).thenReturn(SCHEDULE_ID);
            when(state.getAcademicTerm()).thenReturn(TERM);
            when(state.getStatus()).thenReturn("APPROVED");
            when(schedules.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(state));
            when(schedules.lockPublicationState(SCHEDULE_ID)).thenReturn(Optional.of(state));
            when(schedules.findById(SCHEDULE_ID)).thenReturn(Optional.of(schedule));
            when(schedules.save(schedule)).thenReturn(schedule);
            var baseInstructor = instructor(71);
            baseInstructor.setFacultyId(1L);
            exam = ExamSession.builder().id(1L).examSchedule(schedule)
                    .subject(Subject.builder().id(8L).subjectCode("SYN-QA").subjectName("Synthetic theory").faculty("CNTT")
                            .isGeneral(true).examFormat("MULTIPLE_CHOICE").defaultDuration(90).build())
                    .room(Room.builder().id(12L).roomCode("SYN-LH").roomType("STANDARD").capacity(25).build())
                    .examDate(examDate).timeSlot(1).durationMinutes(90)
                    .invigilators(List.of(baseInstructor)).build();
            when(sessions.findByExamScheduleId(SCHEDULE_ID)).thenReturn(List.of(exam));
        }

        ExamSchedule publish() {
            return service.publishSchedule(SCHEDULE_ID, "qa-admin");
        }
    }

    private static Invigilator instructor(long id) {
        return Invigilator.builder().id(id).fullName("Synthetic invigilator " + id).isActive(true).build();
    }
}
