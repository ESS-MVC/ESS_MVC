package com.ess.modules.solver.optimizer;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Hc07MissingAuthorityRegressionTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final Room LAB = Room.builder().id(71L).capacity(20).roomType("LAB").isActive(true).build();
    private static final List<Invigilator> SAME_DEPARTMENT = List.of(proctor(31L), proctor(32L));

    @ParameterizedTest
    @ValueSource(strings = {"PRACTICAL", "LAB", "COMPUTER_PRACTICE", "ORAL"})
    void dragAndPublicationDoNotMistakeMatchingProctorsForASubjectCatalog(String format) {
        var validator = new HardConstraintValidator();
        var exam = ExamSession.builder().id(91L).subject(subject(format)).examDate(DAY).timeSlot(1)
                .room(LAB).durationMinutes(90).invigilators(SAME_DEPARTMENT).build();
        var publication = validator.validateAll9HardConstraints(List.of(exam), List.of(), true);
        var drag = validator.validateDragDrop(exam, DAY, 1, LAB, List.of());

        for (var conflicts : List.of(publication, drag)) {
            assertEquals(1, conflicts.size());
            var conflict = conflicts.getFirst();
            assertEquals("HC07_DEPARTMENT_UNRESOLVED", conflict.getConflictType());
            assertEquals(91L, conflict.getSessionId1());
            assertTrue(conflict.getDescription().contains("V32"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPUTER_PRACTICE", "ORAL"})
    void solverDoesNotSaveADraftWhenTheOnlySubjectHasNoAuthoritativeDepartment(String format) {
        var schedules = mock(ExamScheduleRepository.class);
        var sessions = mock(ExamSessionRepository.class);
        var rooms = mock(RoomRepository.class);
        var proctors = mock(InvigilatorRepository.class);
        var subjects = mock(SubjectRepository.class);
        when(subjects.findAll()).thenReturn(List.of(subject(format)));
        when(rooms.findAll()).thenReturn(List.of(LAB));
        when(proctors.findAll()).thenReturn(SAME_DEPARTMENT);
        when(schedules.save(any(ExamSchedule.class))).thenAnswer(call -> call.getArgument(0));
        var solver = new ScheduleOptimizationService(schedules, sessions, rooms, subjects, proctors,
                new HardConstraintValidator(), mock(SubjectClusteringService.class));
        var out = solver.runHeuristicSolver("QA-HC07", ScheduleRequestDTO.builder().academicTerm("SYN-QA")
                .startDate(DAY).endDate(DAY).subjectIds(List.of(1L)).solutionCount(1)
                .populationSize(1).maxGenerations(1).build());

        assertEquals("INFEASIBLE", out.getStatus());
        assertEquals(1, out.getHardViolations());
        assertEquals("HC07_DEPARTMENT_UNRESOLVED", out.getRemainingConflicts().getFirst().getConflictType());
        assertTrue(out.getRemainingConflicts().getFirst().getDescription().contains("SYN-HC07"));
        verifyNoInteractions(schedules, sessions);
    }

    private static Subject subject(String format) {
        return Subject.builder().id(1L).subjectCode("SYN-HC07").subjectName("Synthetic subject")
                .defaultDuration(90).faculty("CNTT").examFormat(format).build();
    }

    private static Invigilator proctor(long id) {
        return Invigilator.builder().id(id).facultyId(1L).departmentId(10L).isActive(true).build();
    }
}
