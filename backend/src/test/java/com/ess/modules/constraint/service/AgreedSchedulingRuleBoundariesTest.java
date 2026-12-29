package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.impl.ExamTimeframeServiceImpl;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamScheduleServiceImpl;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgreedSchedulingRuleBoundariesTest {
    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    private final HardConstraintValidator validator = new HardConstraintValidator();
    private final SoftConstraintEvaluator evaluator = new SoftConstraintEvaluator();

    @Test
    void hc05BusyDeclarationDoesNotBlockAnotherSlotOrDay() {
        Invigilator assigned = lecturer(21, 7);
        var exam = ExamSession.builder().id(10L).examDate(MONDAY).timeSlot(2)
                .invigilators(List.of(assigned)).build();
        var sameDayOtherSlot = BusyTimeDTO.builder().teacherId(21L).busyDate(MONDAY).busySlot(1).build();
        var otherDaySameSlot = BusyTimeDTO.builder().teacherId(21L).busyDate(MONDAY.plusDays(1)).busySlot(2).build();
        var conflicts = validator.validateAll9HardConstraints(
                List.of(exam), List.of(sameDayOtherSlot, otherDaySameSlot), false);
        assertFalse(conflicts.stream().anyMatch(c -> "INVIGILATOR_BUSY_TIME".equals(c.getConflictType())));
    }

    @ParameterizedTest
    @CsvSource({
            "COMPUTER_ROOM, COMPUTER_ROOM, false",
            "COMPUTER_ROOM, STANDARD, true",
            "AUDITORIUM, AUDITORIUM, true",
            "AUDITORIUM, STANDARD, true"
    })
    void hc08ChecksDeclaredRoomRequirementWithoutUsingSubjectName(
            String requirement, String roomType, boolean expectMismatch) {
        var subject = Subject.builder().subjectCode("DEMO-Q").subjectName("Sample assessment")
                .specialRoomRequirement(requirement).build();
        var exam = ExamSession.builder().id(11L).examDate(MONDAY).timeSlot(1)
                .subject(subject).room(room(roomType, 100)).build();
        assertEquals(expectMismatch, validator.validateAll9HardConstraints(List.of(exam), List.of(), false)
                .stream().anyMatch(c -> "SPECIAL_ROOM_MISMATCH".equals(c.getConflictType())));
    }

    @Test
    void hc09TimeframeAcceptsSupportedDurationsAndCleanupAtInclusiveEnds() {
        var repository = mock(ExamTimeframeConfigRepository.class);
        when(repository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        when(repository.save(any(ExamTimeframeConfig.class))).thenAnswer(call -> call.getArgument(0));
        var timeframe = new ExamTimeframeServiceImpl(repository);
        var result = timeframe.saveTimeframe(request(15, LocalTime.of(8, 15)));

        assertEquals(4, result.getActiveSlotsPerDay());
        var slots = result.getConfig().getSlots();
        assertEquals(List.of(60, 90, 120, 60),
                slots.stream().map(ExamSlotConfigDTO::getDurationMinutes).toList());
        assertEquals(List.of(15, 30, 30, 15),
                slots.stream().map(ExamSlotConfigDTO::getBufferMinutes).toList());
    }

    @Test
    void hc09RejectsThirtyOneMinuteBufferBeforeAnyRepositoryOperation() {
        var repository = mock(ExamTimeframeConfigRepository.class);
        var timeframe = new ExamTimeframeServiceImpl(repository);
        assertThrows(BusinessException.class, () -> timeframe.saveTimeframe(request(31, LocalTime.of(8, 31))));
        verifyNoInteractions(repository);
    }

    @Test
    void hc09RejectsNextSlotStartingOneMinuteBeforeCleanupCompletes() {
        var repository = mock(ExamTimeframeConfigRepository.class);
        var timeframe = new ExamTimeframeServiceImpl(repository);
        assertThrows(BusinessException.class, () -> timeframe.saveTimeframe(request(15, LocalTime.of(8, 14))));
        verifyNoInteractions(repository);
    }

    @Test
    void sc02DailyPenaltyBeginsAtThirdDutyNotSecond() {
        var assigned = lecturer(21, 7);
        var exams = IntStream.rangeClosed(1, 3).mapToObj(slot -> ExamSession.builder()
                .examDate(MONDAY).timeSlot(slot).invigilators(List.of(assigned)).build()).toList();
        assertEquals(0.0, score("SC-02", 8, exams.subList(0, 2)));
        assertEquals(8.0, score("SC-02", 8, exams));
    }

    @Test
    void sc02DoesNotMixDutyCountsAcrossSeparateDepartments() {
        var scheduled = lecturer(21, 7);
        var otherDepartment = lecturer(22, 8);
        var exams = List.of(ExamSession.builder().examDate(MONDAY).timeSlot(1)
                .invigilators(List.of(scheduled)).build());
        double rulePenalty = evaluator.evaluate(exams, Map.of("SC-02", 8), List.of(scheduled, otherDepartment))
                .getBreakdownByConstraint().get("SC-02");
        assertEquals(0.0, rulePenalty);
    }

    @Test
    void sc03CountsGapDaysNotMultipleSessionsOnSameDay() {
        var mondayFirst = ExamSession.builder().examDate(MONDAY).timeSlot(1).build();
        var mondaySecond = ExamSession.builder().examDate(MONDAY).timeSlot(2).build();
        var tuesday = ExamSession.builder().examDate(MONDAY.plusDays(1)).timeSlot(1).build();
        var wednesday = ExamSession.builder().examDate(MONDAY.plusDays(2)).timeSlot(1).build();
        assertEquals(0.0, score("SC-03", 6, List.of(mondayFirst, mondaySecond, tuesday)));
        assertEquals(6.0, score("SC-03", 6, List.of(mondayFirst, mondaySecond, wednesday)));
    }

    @Test
    void sc04SpecializedSubjectPenaltyStopsOnFirstEligibleDayOfSecondWeek() {
        var calendar = ExamScoringCalendar.from(ExamTimeframeConfig.builder()
                .startDate(MONDAY).endDate(MONDAY.plusDays(13)).build());
        var subject = Subject.builder().subjectCode("SPEC-SYN").isGeneral(false).build();
        var saturday = ExamSession.builder().examDate(MONDAY.plusDays(5)).timeSlot(1).subject(subject).build();
        var nextMonday = ExamSession.builder().examDate(MONDAY.plusDays(7)).timeSlot(1).subject(subject).build();
        var early = evaluator.evaluate(List.of(saturday), Map.of("SC-04", 7), List.of(), calendar);
        var onTime = evaluator.evaluate(List.of(nextMonday), Map.of("SC-04", 7), List.of(), calendar);

        assertEquals(3.5, early.getBreakdownByConstraint().get("SC-04").doubleValue());
        assertTrue(early.getSuboptimalCases().stream().anyMatch(note -> note.contains("SPEC-SYN")));
        assertEquals(0.0, onTime.getBreakdownByConstraint().get("SC-04").doubleValue());
    }

    @ParameterizedTest
    @CsvSource({"79, 2.5", "80, 0.0", "95, 0.0", "96, 2.5"})
    void sc05UsesInclusiveRoomOccupancyThresholds(int registered, double expected) {
        var syntheticRegistrations = IntStream.range(0, registered)
                .mapToObj(id -> StudentRegistration.builder().mssv("SYN-" + id).build()).toList();
        var exam = ExamSession.builder().examDate(MONDAY).timeSlot(1).room(room("STANDARD", 100))
                .registrations(syntheticRegistrations).build();
        assertEquals(expected, score("SC-05", 5, List.of(exam)));
    }


    @ParameterizedTest
    @CsvSource({"60, false", "120, true"})
    void hc09DragMustNotSaveA120MinuteExamInAShorterEnabledSlot(int destinationMinutes, boolean expectMoved) {
        var parentRepo = mock(ExamScheduleRepository.class);
        var sessionRepo = mock(ExamSessionRepository.class);
        var rooms = mock(RoomRepository.class);
        var timeframes = mock(ExamTimeframeConfigRepository.class);
        var service = new ExamScheduleServiceImpl(parentRepo, sessionRepo, rooms, validator, new ScheduleMatrixMapper());
        service.setExamTimeframeConfigRepository(timeframes);

        var schedule = ExamSchedule.builder().id(3L).status("DRAFT").build();
        var room = room("STANDARD", 100);
        var subject = Subject.builder().id(4L).subjectCode("SYN-LENGTH").subjectName("Synthetic exam").faculty("CNTT")
                .examFormat("ESSAY").defaultDuration(120).build();
        var exam = ExamSession.builder().id(7L).examSchedule(schedule).examDate(MONDAY).timeSlot(1)
                .durationMinutes(120).subject(subject).room(room)
                .invigilators(List.of(lecturer(21, 7), lecturer(22, 8))).build();
        var config = ExamTimeframeConfig.builder().startDate(MONDAY).endDate(MONDAY.plusDays(5))
                .slots(List.of(ExamSlotConfig.builder().slotNumber(2).startTime(LocalTime.of(10, 0))
                        .durationMinutes(destinationMinutes).bufferMinutes(15).enabled(true).build())).build();

        when(sessionRepo.findScheduleIdBySessionId(7L)).thenReturn(Optional.of(3L));
        when(parentRepo.findByIdForUpdate(3L)).thenReturn(Optional.of(schedule));
        when(sessionRepo.findById(7L)).thenReturn(Optional.of(exam));
        when(sessionRepo.findDragPeerMetadataRows(3L, 7L)).thenReturn(List.of());
        when(rooms.findById(7L)).thenReturn(Optional.of(room));
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(config));
        when(sessionRepo.save(any(ExamSession.class))).thenAnswer(call -> call.getArgument(0));

        var result = service.moveSession(DragDropDTO.builder().sessionId(7L).targetDate(MONDAY)
                .targetTimeSlot(2).targetRoomId(7L).build());
        assertAll(
                () -> assertEquals(expectMoved, result.isMoved(), "whether the 120-minute exam moved"),
                () -> assertEquals(expectMoved ? 2 : 1, exam.getTimeSlot(), "slot state at the repository boundary"),
                () -> assertEquals(120, exam.getDurationMinutes(), "the move cannot shorten the exam"),
                () -> assertEquals(!expectMoved, result.getConflicts().stream()
                        .anyMatch(conflict -> "HC09_INVALID_TIME_SLOT".equals(conflict.getConflictType())),
                        "an invalid destination must specifically report HC-09"),
                () -> verify(sessionRepo, times(expectMoved ? 1 : 0)).save(any(ExamSession.class)));
    }

    private double score(String code, int weight, List<ExamSession> exams) {
        return evaluator.evaluate(exams, Map.of(code, weight)).getBreakdownByConstraint().get(code);
    }

    private static Room room(String type, int capacity) {
        return Room.builder().id(7L).roomCode("SYN-ROOM").roomType(type).capacity(capacity).build();
    }

    private static Invigilator lecturer(long id, long departmentId) {
        return Invigilator.builder().id(id).fullName("Synthetic Teacher " + id).facultyId(1L)
                .departmentId(departmentId).isActive(true).build();
    }

    private static ExamTimeframeConfigDTO request(int firstBuffer, LocalTime secondStart) {
        return ExamTimeframeConfigDTO.builder().startDate(MONDAY).endDate(MONDAY.plusDays(5)).requiredSlots(1)
                .slots(List.of(
                        new ExamSlotConfigDTO(1, "T1", LocalTime.of(7, 0), 60, firstBuffer, true),
                        new ExamSlotConfigDTO(2, "T2", secondStart, 90, 30, true),
                        new ExamSlotConfigDTO(3, "T3", LocalTime.of(13, 0), 120, 30, true),
                        new ExamSlotConfigDTO(4, "T4", LocalTime.of(15, 30), 60, 15, true)))
                .build();
    }
}
