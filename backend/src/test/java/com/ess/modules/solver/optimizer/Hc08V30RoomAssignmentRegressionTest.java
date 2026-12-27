package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Hc08V30RoomAssignmentRegressionTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private final Room standard = room(1L, "STANDARD");
    private final Room computer = room(2L, "COMPUTER_ROOM");
    private final Room lab = room(5L, "LAB");
    private final HardConstraintValidator validator = new HardConstraintValidator();
    private final List<Invigilator> proctors = List.of(proctor(1L), proctor(2L), proctor(3L));

    {
        // Synthetic department authority keeps this regression focused on room compatibility.
        var hc07 = new Hc07DepartmentPolicy();

        validator.setHc07DepartmentPolicy(hc07);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPUTER_PRACTICE", "PRACTICAL", "LAB"})
    void validatesTheActualPracticeFormatIndependentlyOfTheNameAndRoomHint(String format) {
        // Retains the HC08 dimension of V30's computerPracticeChecksFacultyDepartmentAndRoomWithIndependentFlags.
        var session = session(subject("Algorithms", format, "NONE"), standard);
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(session), List.of(), true)));
        assertTrue(roomMismatch(validator.validateDragDrop(session, DAY, 1, standard, List.of())));
        session.setRoom(computer);
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(session), List.of(), true)));
        assertTrue(roomMismatch(validator.validateDragDrop(session, DAY, 1, computer, List.of())));
        session.setRoom(lab);
        assertFalse(roomMismatch(validator.validateAll9HardConstraints(List.of(session), List.of(), true)));
        assertFalse(roomMismatch(validator.validateDragDrop(session, DAY, 1, lab, List.of())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tin học đại cương", "Lập trình Java"})
    void theoryTitleAloneDoesNotImplyAComputerRoom(String title) {
        var session = session(subject(title, "ESSAY", "NONE"), standard);
        assertFalse(roomMismatch(validator.validateAll9HardConstraints(List.of(session), List.of(), true)));
        assertFalse(roomMismatch(validator.validateDragDrop(session, DAY, 1, standard, List.of())));
    }

    @Test
    void solverRejectsWrongRoomForExplicitPracticeThenAllowsACompatibleRoom() {
        var subject = subject("Algorithms", "COMPUTER_PRACTICE", "NONE");
        assertEquals("INFEASIBLE", solve(subject, standard).getStatus());
        assertEquals("INFEASIBLE", solve(subject, standard, computer).getStatus());
        var fitted = solve(subject, standard, computer, lab);
        assertEquals("DRAFT", fitted.getStatus());
        assertEquals(5L, fitted.getExamSessions().getFirst().getRoom().getId());
    }

    @Test
    void solverDoesNotRequireComputerRoomForExplicitTheoryTitle() {
        var fitted = solve(subject("Lập trình Java", "ESSAY", "NONE"), standard);
        assertEquals("DRAFT", fitted.getStatus());
        assertEquals(1L, fitted.getExamSessions().getFirst().getRoom().getId());
    }

    @Test
    void preflightRecognizesTheSameSpecialRoomAsTheValidatorAndSolver() {
        var special = room(3L, "SPECIAL_ROOM");
        var required = subject("Synthetic special exam", "ESSAY", "SPECIAL_ROOM");
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(session(required, special)), List.of(), true)));
        assertEquals("INFEASIBLE", solve(required, special).getStatus());

        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        var invigilators = mock(InvigilatorRepository.class);
        var busyTimes = mock(com.ess.modules.lecturer.repository.LecturerBusyTimeRepository.class);
        var checker = new BottleneckAnalysisServiceImpl(rooms, subjects, invigilators, busyTimes,
                mock(ExamScheduleRepository.class), mock(ExamSessionRepository.class));
        when(rooms.findAll()).thenReturn(List.of(special));
        when(subjects.findAll()).thenReturn(List.of(required));
        when(invigilators.findAll()).thenReturn(proctors);
        var result = checker.analyzeBottlenecks(ScheduleRequestDTO.builder().academicTerm("SYNTHETIC-HC08")
                .startDate(DAY).endDate(DAY).build());
        assertTrue(checker.hasInfeasibleBottlenecks(result));
    }

    @ParameterizedTest
    @ValueSource(strings = {"STANDARD", "COMPUTER_ROOM", "LAB", "AUDITORIUM", "SPECIAL_ROOM"})
    void drawingRequiresTheExactRoomInHardValidationAndDragDrop(String wrongType) {
        var drawing = room(3L, "DRAWING");
        var wrong = room(4L, wrongType);
        var subject = subject("Vẽ kỹ thuật", "ESSAY", "DRAWING");
        var scheduled = session(subject, drawing);

        // The new campus decision supersedes accepting DRAWING for new schedules.
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(scheduled), List.of(), true)));
        assertTrue(roomMismatch(validator.validateDragDrop(scheduled, DAY, 1, wrong, List.of())));
        assertTrue(roomMismatch(validator.validateDragDrop(scheduled, DAY, 1, drawing, List.of())));
        scheduled.setRoom(wrong);
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(scheduled), List.of(), true)));
    }

    @Test
    void anExplicitDrawingRequirementNeverFallsBackToComputerLab() {
        var subject = subject("Vẽ kỹ thuật thực hành", "ESSAY", "DRAWING");
        var drawing = room(3L, "DRAWING");
        assertEquals("INFEASIBLE", solve(subject, standard, computer).getStatus());
        var blockedEvenWithHistoricalRoom = solve(subject, standard, computer, drawing);
        assertEquals("INFEASIBLE", blockedEvenWithHistoricalRoom.getStatus());

        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        var invigilators = mock(InvigilatorRepository.class);
        var busyTimes = mock(com.ess.modules.lecturer.repository.LecturerBusyTimeRepository.class);
        var checker = new BottleneckAnalysisServiceImpl(rooms, subjects, invigilators, busyTimes,
                mock(ExamScheduleRepository.class), mock(ExamSessionRepository.class));
        // The explicit ESSAY format wins over a misleading title; Solver uses the same two-department rule.
        var demoCatalog = new Hc07DepartmentPolicy();

        checker.setHc07DepartmentPolicy(demoCatalog);
        var tinyTheoryRoom = room(4L, "STANDARD");
        tinyTheoryRoom.setCapacity(1);
        when(rooms.findAll()).thenReturn(List.of(tinyTheoryRoom, computer), List.of(tinyTheoryRoom, computer, drawing));
        when(subjects.findAll()).thenReturn(List.of(subject));
        when(invigilators.findAll()).thenReturn(proctors);
        var request = ScheduleRequestDTO.builder().academicTerm("SYNTHETIC-HC08")
                .startDate(DAY).endDate(DAY).build();
        var blocked = checker.analyzeBottlenecks(request);
        assertTrue(blocked.stream().anyMatch(item -> item.getMessage().contains("DRAWING")));
        assertTrue(checker.hasInfeasibleBottlenecks(blocked));

        var ready = checker.analyzeBottlenecks(request);
        assertTrue(checker.hasInfeasibleBottlenecks(ready),
                () -> ready.stream().map(item -> item.getMessage()).toList().toString());
    }

    @Test
    void contradictoryLegacyComputerExamWithDrawingRequirementCannotBePlacedOrPublished() {
        var contradictory = subject("Môn nhập sai", "COMPUTER_PRACTICE", "DRAWING");
        var drawing = room(3L, "DRAWING");
        assertEquals("INFEASIBLE", solve(contradictory, standard, computer, drawing).getStatus());
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(
                List.of(session(contradictory, drawing)), List.of(), true)));
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(
                List.of(session(contradictory, computer)), List.of(), true)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPUTER_PRACTICE", "ORAL"})
    void dedicatedCampusLabRejectsComputerRoomForPracticalAndOral(String format) {
        var subject = subject("Môn TH/VĐ", format, "LAB");
        var lab=room(5L,"LAB");
        var scheduled=session(subject,computer);
        assertTrue(roomMismatch(validator.validateAll9HardConstraints(List.of(scheduled),List.of(),true)));
        assertTrue(roomMismatch(validator.validateDragDrop(scheduled,DAY,1,computer,List.of())));
        scheduled.setRoom(lab);
        assertFalse(roomMismatch(validator.validateAll9HardConstraints(List.of(scheduled),List.of(),true)));
        assertFalse(roomMismatch(validator.validateDragDrop(scheduled,DAY,1,lab,List.of())));
        assertEquals("INFEASIBLE",solve(subject,computer).getStatus());
        assertEquals("LAB",solve(subject,computer,lab).getExamSessions().getFirst().getRoom().getRoomType());
    }

    private ExamSchedule solve(Subject subject, Room... choices) {
        var schedules = mock(ExamScheduleRepository.class);
        var sessions = mock(ExamSessionRepository.class);
        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        var invigilators = mock(InvigilatorRepository.class);
        var clustering = mock(SubjectClusteringService.class);
        var solver = new ScheduleOptimizationService(schedules, sessions, rooms, subjects, invigilators,
                validator, clustering);
        when(rooms.findAll()).thenReturn(List.of(choices));
        when(subjects.findAll()).thenReturn(List.of(subject));
        when(invigilators.findAll()).thenReturn(proctors);
        when(schedules.save(any(ExamSchedule.class))).thenAnswer(i -> i.getArgument(0));
        solver.runHeuristicSolver("synthetic-hc08-v30", ScheduleRequestDTO.builder().academicTerm("SYNTHETIC-HC08")
                .startDate(DAY).endDate(DAY).solutionCount(1).populationSize(1).maxGenerations(1).build());
        var capture = ArgumentCaptor.forClass(ExamSchedule.class);
        verify(schedules).save(capture.capture());
        return capture.getValue();
    }

    private static boolean roomMismatch(List<Conflict> conflicts) {
        return conflicts.stream().anyMatch(c -> "SPECIAL_ROOM_MISMATCH".equals(c.getConflictType()));
    }

    private ExamSession session(Subject subject, Room room) {
        return ExamSession.builder().id(10L).examDate(DAY).timeSlot(1).durationMinutes(90).room(room)
                .subject(subject).invigilators(proctors).registrations(List.of()).build();
    }

    private static Room room(Long id, String type) {
        return Room.builder().id(id).roomCode("R" + id).roomType(type).capacity(30).isActive(true).build();
    }

    private static Subject subject(String title, String format, String requirement) {
        return Subject.builder().id(1L).subjectCode("SYN-HC08").responsibleDepartmentId(8L).subjectName(title).faculty("CNTT")
                .examFormat(format).specialRoomRequirement(requirement)
                .expectedStudents(4).defaultDuration(90).build();
    }

    private static Invigilator proctor(Long id) {
        return Invigilator.builder().id(id).teacherCode("GT" + id).facultyId(1L).departmentId(id == 2L ? 9L : 8L)
                .maxDutySlots(4).isActive(true).build();
    }
}
