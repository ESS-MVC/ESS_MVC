package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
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
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SolverClusterPreferenceRegressionTest {
    private static final LocalDate START = LocalDate.of(2027, 1, 4);
    private static final LocalDate FIRST_MAJOR = START.plusDays(8);
    private static final LocalDate LAST_MAJOR = FIRST_MAJOR.plusDays(1);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void majorUsesV30PreferredWindowButFallsBackWhenQualifiedProctorIsBusy(boolean preferredWorks) {
        // Mon–Sat are the first six eligible days; Sun does not count; the next Mon is a holiday.
        Set<LocalDate> holiday = Set.of(START.plusDays(7));
        List<LecturerBusyTime> busy = preferredWorks ? List.of() : List.of(
                busy(FIRST_MAJOR), busy(LAST_MAJOR));
        ExamSession placement = solve(null, LAST_MAJOR, holiday, busy);
        assertEquals(preferredWorks ? FIRST_MAJOR : START, placement.getExamDate(),
                "Prefer the first feasible date in the existing major window; do not make it a hard gate");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void solverPrefersExactThirdEligibleWeekButFallsBackWhenOutsideTheRequest(boolean weekThreeAvailable) {
        // This is the placement oracle restored from the V30 CoreSolverAndQueueTest.
        LocalDate end = START.plusDays(weekThreeAvailable ? 16 : 4);
        var placement = solve(3, end, Set.of(), List.of());
        assertEquals(weekThreeAvailable ? START.plusDays(14) : START, placement.getExamDate());
    }

    private static ExamSession solve(Integer week, LocalDate end, Set<LocalDate> holiday, List<LecturerBusyTime> busy) {
        var exams = mock(ExamScheduleRepository.class);
        var sessions = mock(ExamSessionRepository.class);
        var rooms = mock(RoomRepository.class);
        var subjects = mock(SubjectRepository.class);
        var invigilators = mock(InvigilatorRepository.class);
        var timeframe = mock(ExamTimeframeConfigRepository.class);
        var busyTimes = mock(LecturerBusyTimeRepository.class);

        when(subjects.findAll()).thenReturn(List.of(Subject.builder().id(1L).subjectCode("QA-MAJOR")
                .subjectName("Synthetic major theory").isGeneral(false).faculty("CNTT").examFormat("ESSAY")
                .targetWeek(week).defaultDuration(60).expectedStudents(2).build()));
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(1L)
                .roomCode("QA-ROOM").roomType("STANDARD").capacity(25).isActive(true).build()));
        when(invigilators.findAll()).thenReturn(List.of(
                Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).maxDutySlots(4).isActive(true).build(),
                Invigilator.builder().id(2L).facultyId(1L).departmentId(20L).maxDutySlots(4).isActive(true).build()));
        when(busyTimes.findAll()).thenReturn(busy);
        when(timeframe.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(START).endDate(end).requiredSlots(1).excludedDates(holiday).slots(List.of(
                        ExamSlotConfig.builder().slotNumber(1).enabled(true).durationMinutes(90)
                                .startTime(LocalTime.of(7, 0)).bufferMinutes(15).build())).build()));
        when(exams.save(any(ExamSchedule.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new ScheduleOptimizationService(exams, sessions, rooms, subjects, invigilators,
                new HardConstraintValidator(), new SubjectClusteringServiceImpl(subjects));
        service.setExamTimeframeConfigRepository(timeframe);
        service.setLecturerBusyTimeRepository(busyTimes);

        var result = service.runHeuristicSolver("JOB-CLUSTER-59", ScheduleRequestDTO.builder()
                .academicTerm("SYN-59").startDate(START).endDate(end).subjectIds(List.of(1L))
                .populationSize(1).maxGenerations(1).solutionCount(1).build());

        // The synchronous helper returns a candidate; its asynchronous caller publishes terminal state.
        assertEquals(0, result.getHardViolations());
        var captor = org.mockito.ArgumentCaptor.forClass(ExamSchedule.class);
        verify(exams).save(captor.capture());
        assertEquals("DRAFT", captor.getValue().getStatus());
        var placement = captor.getValue().getExamSessions().getFirst();
        assertEquals("QA-MAJOR", placement.getSubject().getSubjectCode());
        assertEquals(1L, placement.getRoom().getId());
        assertEquals(1, placement.getTimeSlot());
        assertEquals(60, placement.getDurationMinutes(), "Keep the catalog duration in a 90-minute slot");
        return placement;
    }

    private static LecturerBusyTime busy(LocalDate date) {
        return LecturerBusyTime.builder().teacherId(1L).busyDate(date).busySlot(1).build();
    }
}
