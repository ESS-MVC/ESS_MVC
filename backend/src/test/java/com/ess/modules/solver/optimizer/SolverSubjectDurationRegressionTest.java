package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SolverSubjectDurationRegressionTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);

    @Mock private ExamScheduleRepository schedules;
    @Mock private ExamSessionRepository sessions;
    @Mock private RoomRepository rooms;
    @Mock private SubjectRepository subjects;
    @Mock private InvigilatorRepository invigilators;
    @Mock private ExamTimeframeConfigRepository timeframes;
    @Mock private SubjectClusteringService clustering;

    private ScheduleOptimizationService solver;

    @BeforeEach
    void setup() {
        solver = new ScheduleOptimizationService(schedules, sessions, rooms, subjects, invigilators,
                new HardConstraintValidator(), clustering);
        solver.setExamTimeframeConfigRepository(timeframes);
        lenient().when(rooms.findAll()).thenReturn(List.of(
                Room.builder().id(1L).roomCode("R01").roomType("STANDARD").capacity(25).isActive(true).build()));
        lenient().when(invigilators.findAll()).thenReturn(List.of(
                Invigilator.builder().id(1L).teacherCode("GT01").facultyId(1L).departmentId(10L).maxDutySlots(2).isActive(true).build(),
                Invigilator.builder().id(2L).teacherCode("GT02").facultyId(1L).departmentId(20L).maxDutySlots(2).isActive(true).build()));
    }

    private void allowScheduleSave() {
        when(schedules.save(any(ExamSchedule.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void rejectsKnownSubjectWhenOnlyEnabledSlotIsTooShort() {
        allowScheduleSave();
        defineSubject(120);
        configure(slot(1, 60));
        var result = solver.runHeuristicSolver("120-only-60", request());
        assertEquals("INFEASIBLE", result.getStatus());
        assertEquals(1, result.getHardViolations(), "One unplaced subject has one duration diagnostic");
        assertTrue(result.getRemainingConflicts().stream()
                .anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
        var preview = saved();
        assertEquals("INFEASIBLE", preview.getStatus());
        assertTrue(preview.getExamSessions().isEmpty());
    }

    @Test
    void skipsShortSlotAndUsesExactCapacityWithoutTruncation() {
        allowScheduleSave();
        defineSubject(120);
        configure(slot(1, 60), slot(2, 120));
        var result = solver.runHeuristicSolver("120-mixed-slots", request());
        assertEquals(0, result.getHardViolations());
        var draft = saved();
        assertEquals("DRAFT", draft.getStatus());
        assertEquals(1, draft.getExamSessions().size());
        assertEquals(2, draft.getExamSessions().getFirst().getTimeSlot());
        assertEquals(120, draft.getExamSessions().getFirst().getDurationMinutes());
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 90, 120})
    void storesCatalogDurationNotLongerSlotAllocation(int minutes) {
        allowScheduleSave();
        defineSubject(minutes);
        configure(slot(1, 120));
        var result = solver.runHeuristicSolver("fits-120", request());
        assertEquals(0, result.getHardViolations());
        var actual = saved().getExamSessions().getFirst();
        assertEquals(1, actual.getTimeSlot());
        assertEquals(minutes, actual.getDurationMinutes());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 59, 75, 105, 121})
    void invalidCatalogDurationIsInfeasibleWithoutPersistence(int minutes) {
        defineSubject(minutes);
        var result = solver.runHeuristicSolver("invalid-duration", request());
        assertEquals("INFEASIBLE", result.getStatus());
        assertTrue(result.getRemainingConflicts().stream().anyMatch(c -> "HC09_INVALID_TIME_SLOT".equals(c.getConflictType())));
        verifyNoInteractions(schedules);
    }

    @Test
    void retainsSubjectDurationWithNoConfiguredSlots() {
        allowScheduleSave();
        defineSubject(90);
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        var result = solver.runHeuristicSolver("no-config", request());
        assertEquals(0, result.getHardViolations());
        assertEquals(90, saved().getExamSessions().getFirst().getDurationMinutes());
    }

    @Test
    void usesOnlyTheIntersectionOfRequestedAndConfiguredDates() {
        defineSubject(60);
        allowScheduleSave();
        var onlyConfiguredDate = DAY.plusDays(2);
        configureDates(onlyConfiguredDate, onlyConfiguredDate, slot(1, 90), slot(2, 90, false));
        var result = solver.runHeuristicSolver("overlapping-timeframe",
                request(DAY.plusDays(1), DAY.plusDays(3)));
        assertEquals(0, result.getHardViolations());
        var draft = saved();
        assertEquals("DRAFT", draft.getStatus());
        assertEquals(1, draft.getExamSessions().size());
        var exam = draft.getExamSessions().getFirst();
        assertEquals(onlyConfiguredDate, exam.getExamDate());
        assertEquals(1, exam.getTimeSlot());
        assertEquals(60, exam.getDurationMinutes());
    }

    @ParameterizedTest
    @ValueSource(ints = {-2, 2})
    void rejectsRequestedDatesOutsideTheConfiguredRangeWithoutSaving(int dayOffset) {
        defineSubject(90);
        configure(slot(1, 90));
        var requested = DAY.plusDays(dayOffset);
        var result = solver.runHeuristicSolver("outside-timeframe", request(requested, requested));
        assertEquals("INFEASIBLE", result.getStatus());
        assertEquals("TIMEFRAME_OUT_OF_RANGE", result.getRemainingConflicts().getFirst().getConflictType());
        verifyNoInteractions(schedules);
    }

    @Test
    void rejectsPersistedConfigurationWithAllSlotsDisabledWithoutSaving() {
        defineSubject(90);
        configure(slot(1, 90, false), slot(2, 90, false), slot(3, 90, false), slot(4, 90, false));
        var result = solver.runHeuristicSolver("no-enabled-slots", request());
        assertEquals("INFEASIBLE", result.getStatus());
        assertEquals("TIMEFRAME_SLOT_DISABLED", result.getRemainingConflicts().getFirst().getConflictType());
        verifyNoInteractions(schedules);
    }

    private void defineSubject(int duration) {
        when(subjects.findAll()).thenReturn(List.of(Subject.builder().id(1L).subjectCode("DURATION57")
                .subjectName("Synthetic fixture only").examFormat("ESSAY").faculty("CNTT")
                .defaultDuration(duration).expectedStudents(4).build()));
    }

    private void configure(ExamSlotConfig... slots) {
        configureDates(DAY, DAY, slots);
    }

    private void configureDates(LocalDate from, LocalDate to, ExamSlotConfig... slots) {
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(from).endDate(to).requiredSlots(slots.length).slots(List.of(slots)).build()));
    }

    private ExamSlotConfig slot(int num, int duration) {
        return slot(num, duration, true);
    }

    private ExamSlotConfig slot(int num, int duration, boolean enabled) {
        var hour = switch (num) {
            case 1 -> 7;
            case 2 -> 9;
            case 3 -> 13;
            default -> 15;
        };
        return ExamSlotConfig.builder().slotNumber(num).durationMinutes(duration).bufferMinutes(15)
                .startTime(LocalTime.of(hour, 0)).enabled(enabled).build();
    }

    private ScheduleRequestDTO request() {
        return request(DAY, DAY);
    }

    private ScheduleRequestDTO request(LocalDate from, LocalDate to) {
        return ScheduleRequestDTO.builder().academicTerm("SYNTHETIC-57")
                .startDate(from).endDate(to).solutionCount(1).populationSize(1).maxGenerations(1).build();
    }

    private ExamSchedule saved() {
        var saved = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(schedules).save(saved.capture());
        return saved.getValue();
    }
}

