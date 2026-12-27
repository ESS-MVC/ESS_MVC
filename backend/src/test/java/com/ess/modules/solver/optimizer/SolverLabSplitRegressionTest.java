
package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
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
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SolverLabSplitRegressionTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final String TERM = "2027-2028_HK1";
    private static final String COURSE = "SYNTH-PRAC";
    private static final String DRAWING = "SYNTH-DRAW";

    @Test
    void schedulesOneGeneralMultipleChoiceRoomWithOnlyOneEligibleInvigilator() {
        Fixture f = new Fixture(12);
        var subject = f.subjects.getFirst();
        subject.setSubjectName("Môn đại cương tổng hợp");
        subject.setGeneral(true);
        subject.setExamFormat("MULTIPLE_CHOICE");
        subject.setSpecialRoomRequirement("NONE");
        f.proctors.removeIf(proctor -> proctor.getId() != 1L);

        var result = f.solve();
        assertThat(result.getHardViolations()).isZero();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).hasSize(1);
        assertThat(sessions.getFirst().getInvigilators()).extracting(Invigilator::getId).containsExactly(1L);
        assertThat(sessions.getFirst().getRegistrations()).hasSize(12);
    }

    @Test
    void multipleChoiceSubjectRequiringLabReusesOneProctorAcrossConsecutiveShifts() {
        Fixture f = new Fixture(45);
        var subject = f.subjects.getFirst();
        subject.setSubjectName("Bài thi trắc nghiệm đại cương");
        subject.setExamFormat("MULTIPLE_CHOICE");
        subject.setGeneral(true);
        f.proctors.removeIf(proctor -> proctor.getId() != 1L);

        var result = f.solve();
        assertThat(result.getHardViolations()).isZero();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).extracting(ExamSession::getTimeSlot).containsExactly(1, 2, 3);
        assertThat(sessions).allSatisfy(session ->
                assertThat(session.getInvigilators()).extracting(Invigilator::getId).containsExactly(1L));
        assertThat(sessions.stream().flatMap(session -> session.getRegistrations().stream())
                .map(StudentRegistration::getMssv).toList()).hasSize(45).doesNotHaveDuplicates();
    }

    @Test
    void splits45EligibleStudentsIntoThreeConsecutiveLabShiftsWithNoDuplication() {
        Fixture f = new Fixture(45);
        f.enrollments.add(enrollment(COURSE, student(1), TERM, true)); // duplicate section row
        f.enrollments.add(enrollment(COURSE, "WRONG-TERM", "2027-2028_HK2", true));
        f.enrollments.add(enrollment(COURSE, "INELIGIBLE", TERM, false));

        var result = f.solve();
        assertThat(result.getHardViolations()).isZero();
        assertThat(result.getRemainingConflicts()).isEmpty();
        var draft = f.saved();
        assertThat(draft.getStatus()).isEqualTo("DRAFT");
        requireLabGroups(draft, List.of(1, 2, 3), 45);
    }

    @Test
    void skipsAnUnavailableFirstSlotAndUsesTheNextAdjacentWindow() {
        Fixture f = new Fixture(45);
        f.busyTimes.add(busy(1, 1));

        assertThat(f.solve().getHardViolations()).isZero();
        requireLabGroups(f.saved(), List.of(2, 3, 4), 45);
    }

    @Test
    void partitionsActualParticipantsWhenAnotherSubjectAlreadyOccupiesOneStudentsSlot() {
        Fixture f = new Fixture(45);
        f.slots.set(3, slot(4, 90, false));
        f.subjects.add(Subject.builder().id(102L).subjectCode(DRAWING).subjectName("Synthetic drawing")
                .faculty("Kinh tế").examFormat("ESSAY").specialRoomRequirement("COMPUTER_ROOM").targetWeek(1).defaultDuration(90).build());
        f.rooms.add(room(33, "COMPUTER_ROOM", 15));
        f.enrollments.add(enrollment(DRAWING, student(1), TERM, true));
        var drawingTeacher1 = proctor(4, 3);
        var drawingTeacher2 = proctor(5, 3);
        drawingTeacher1.setFacultyId(3L);
        drawingTeacher2.setFacultyId(3L);
        f.proctors.addAll(List.of(drawingTeacher1, drawingTeacher2));

        var result = f.solve();
        assertThat(result.getHardViolations()).isZero();
        var saved = f.saved();
        requireLabGroups(saved, List.of(1, 2, 3), 45);
        var drawing = saved.getExamSessions().stream()
                .filter(session -> DRAWING.equals(session.getSubject().getSubjectCode()))
                .findFirst().orElseThrow();
        assertThat(drawing.getTimeSlot()).isEqualTo(1);
        var labSlot1 = saved.getExamSessions().stream()
                .filter(session -> COURSE.equals(session.getSubject().getSubjectCode()) && session.getTimeSlot() == 1)
                .findFirst().orElseThrow();
        assertThat(labSlot1.getRegistrations()).extracting(StudentRegistration::getMssv).doesNotContain(student(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"busy", "quota", "disabled-middle-slot", "short-middle-slot", "non-lab"})
    void noPartialSplitIsSavedWhenTheCohortCannotFitOneConsecutiveDay(String blocker) {
        Fixture f = new Fixture(45);
        switch (blocker) {
            case "busy" -> f.busyTimes.add(busy(1, 2));
            case "quota" -> f.proctors.forEach(invigilator -> invigilator.setMaxDutySlots(2));
            case "disabled-middle-slot" -> f.slots.set(1, slot(2, 90, false));
            case "short-middle-slot" -> f.slots.set(1, slot(2, 60, true));
            case "non-lab" -> {
                f.subjects.getFirst().setExamFormat("ORAL");
                f.subjects.getFirst().setSpecialRoomRequirement("DRAWING");
                f.rooms.add(room(33, "DRAWING", 20));
            }
            default -> throw new IllegalArgumentException(blocker);
        }

        var result = f.solve();
        assertThat(result.getStatus()).isEqualTo("INFEASIBLE");
        assertThat(result.getHardViolations()).isPositive();
        var diagnostic = f.saved();
        assertThat(diagnostic.getStatus()).isEqualTo("INFEASIBLE");
        assertThat(diagnostic.getExamSessions()).isEmpty();
    }

    @Test
    void neverSpreadsOneLabSubjectAcrossDaysToBypassTheSameDayLimit() {
        Fixture f = new Fixture(81);
        f.last = DAY.plusDays(1);
        f.proctors.forEach(invigilator -> invigilator.setMaxDutySlots(5));

        var result = f.solve();

        assertThat(result.getStatus()).isEqualTo("INFEASIBLE");
        assertThat(f.saved().getExamSessions()).isEmpty();
    }

    @Test
    void preservesParallelPlacementWhenTwoLabsCanSeatTheWholeCohortAtOnce() {
        Fixture f = new Fixture(45);
        f.rooms.add(room(33, "LAB", 30));
        f.proctors.add(proctor(4, 3));
        f.proctors.add(proctor(5, 3));
        f.sameDepartmentFixtureCodes = Set.of("GT1", "GT2", "GT4", "GT5");

        assertThat(f.solve().getHardViolations()).isZero();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).hasSize(2).extracting(ExamSession::getTimeSlot).containsOnly(1);
        assertThat(sessions).extracting(s -> s.getRoom().getId()).containsExactlyInAnyOrder(11L, 33L);
        assertThat(sessions.stream().mapToInt(s -> s.getRegistrations().size()).sum()).isEqualTo(45);
    }

    @Test
    void ordinaryCoursesCannotReuseTheSameRoomAndShift() {
        Fixture f = new Fixture(8);
        f.rooms.removeIf(room -> room.getId() != 11L);
        f.proctors.add(proctor(4, 3));
        String lecture = "SYNTH-LECTURE";
        f.subjects.add(Subject.builder().id(102L).subjectCode(lecture).subjectName("Synthetic lecture")
                .faculty("CNTT").examFormat("ESSAY").specialRoomRequirement("NONE")
                .expectedStudents(8).defaultDuration(90).build());
        for (int i = 21; i <= 28; i++) f.enrollments.add(enrollment(lecture, student(i), TERM, true));

        var result = f.solve();
        assertThat(result.getHardViolations()).isZero();
        assertThat(result.getRemainingConflicts()).isEmpty();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).hasSize(2)
                .extracting(s -> s.getRoom().getId()).containsOnly(11L);
        assertThat(sessions).extracting(ExamSession::getTimeSlot).containsExactly(1, 2);
        assertThat(sessions).allSatisfy(session -> assertThat(session.getRegistrations()).hasSize(8));
    }

    @Test
    void backtracksPairChoiceToKeepTheOnlyLastSlotPairWithinQuota() {
        Fixture f = new Fixture(45);
        f.slots.set(3, slot(4, 90, false));
        f.proctors.clear();
        f.proctors.addAll(List.of(proctor(1, 2), proctor(2, 2), proctor(3, 2)));
        f.sameDepartmentFixtureCodes = Set.of("GT1", "GT2", "GT3");
        f.busyTimes.add(busy(3, 3));

        assertThat(f.solve().getHardViolations()).isZero();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).extracting(ExamSession::getTimeSlot).containsExactly(1, 2, 3);
        assertThat(sessions.get(2).getInvigilators()).extracting(Invigilator::getId).containsExactlyInAnyOrder(1L, 2L);
        for (var session : sessions.subList(0, 2)) {
            assertThat(session.getInvigilators()).extracting(Invigilator::getId).hasSize(2).contains(3L);
        }
        assertThat(sessions.stream().flatMap(s -> s.getInvigilators().stream())
                .collect(java.util.stream.Collectors.groupingBy(Invigilator::getId, java.util.stream.Collectors.counting())))
                .containsExactlyInAnyOrderEntriesOf(java.util.Map.of(1L, 2L, 2L, 2L, 3L, 2L));
        assertThat(sessions.stream().flatMap(s -> s.getRegistrations().stream()).map(StudentRegistration::getMssv).toList())
                .hasSize(45).doesNotHaveDuplicates();
    }

    @Test
    void usesStaffingCapacityBoundInsteadOfDiscardingTheOnlyFeasibleLargeLayout() {
        Fixture f = new Fixture(315);
        for (int i = 31; i <= 34; i++) f.rooms.add(room(i, "LAB", 20));
        f.proctors.clear();
        for (int i = 1; i <= 10; i++) {
            f.proctors.add(proctor(i, 4));
            if (i > 2) f.busyTimes.add(busy(i, 4));
        }
        f.sameDepartmentFixtureCodes = f.proctors.stream().map(Invigilator::getTeacherCode).collect(java.util.stream.Collectors.toSet());

        assertThat(f.solve().getHardViolations()).isZero();
        var sessions = f.saved().getExamSessions();
        assertThat(sessions).hasSize(16).extracting(ExamSession::getExamDate).containsOnly(DAY);
        assertThat(sessions.stream().collect(java.util.stream.Collectors.groupingBy(
                ExamSession::getTimeSlot, java.util.stream.Collectors.counting())))
                .containsExactlyInAnyOrderEntriesOf(java.util.Map.of(1, 5L, 2, 5L, 3, 5L, 4, 1L));
        assertThat(sessions.stream().flatMap(s -> s.getRegistrations().stream()).map(StudentRegistration::getMssv).toList())
                .hasSize(315).doesNotHaveDuplicates();
        var finalSlot = sessions.stream().filter(s -> s.getTimeSlot() == 4).findFirst().orElseThrow();
        assertThat(finalSlot.getInvigilators()).extracting(Invigilator::getId).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void reportsAnActuallyImpossibleSplitWithoutPersistingAnyOfItsStagedCohorts() {
        Fixture f = new Fixture(45);
        f.slots.set(3, slot(4, 90, false));
        f.proctors.clear();
        f.proctors.addAll(List.of(proctor(1, 2), proctor(2, 2), proctor(3, 2)));
        f.sameDepartmentFixtureCodes = Set.of("GT1", "GT2", "GT3");
        f.busyTimes.add(busy(3, 2));
        f.busyTimes.add(busy(3, 3));

        assertThat(f.solve().getStatus()).isEqualTo("INFEASIBLE");
        assertThat(f.saved().getExamSessions()).isEmpty();
    }

    private static void requireLabGroups(ExamSchedule draft, List<Integer> slots, int students) {
        var labs = draft.getExamSessions().stream()
                .filter(s -> COURSE.equals(s.getSubject().getSubjectCode())).toList();
        assertThat(labs).extracting(ExamSession::getExamDate).containsOnly(DAY);
        assertThat(labs).extracting(ExamSession::getTimeSlot).containsExactlyElementsOf(slots);
        assertThat(labs).extracting(ExamSession::getDurationMinutes).containsOnly(90);
        assertThat(labs).extracting(s -> s.getRoom().getId()).containsOnly(11L);
        for (ExamSession session : labs) {
            assertThat(session.getRegistrations()).hasSizeBetween(1, 20);
            assertThat(session.getInvigilators()).extracting(Invigilator::getTeacherCode)
                    .containsExactlyInAnyOrder("GT1", "GT2");
        }
        var assignments = labs.stream().flatMap(s -> s.getRegistrations().stream())
                .map(StudentRegistration::getMssv).toList();
        assertThat(assignments).hasSize(students).doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, students).mapToObj(SolverLabSplitRegressionTest::student).toList());
    }

    private static LecturerBusyTime busy(int id, int shift) {
        return LecturerBusyTime.builder().id(1L).teacherId((long) id).busyDate(DAY).busySlot(shift).build();
    }

    private static Invigilator proctor(int id, int quota) {
        return Invigilator.builder().id((long) id).teacherCode("GT" + id).fullName("Synthetic lecturer")
                .facultyId(1L).departmentId((long) (10 + id)).maxDutySlots(quota).isActive(true).build();
    }

    private static Room room(long id, String type, int capacity) {
        return Room.builder().id(id).roomCode("QA-" + id).roomType(type).capacity(capacity).isActive(true).build();
    }

    private static StudentEnrollment enrollment(String subject, String code, String term, boolean eligible) {
        return StudentEnrollment.builder().subjectCode(subject).studentCode(code).semesterId(term)
                .isEligible(eligible).courseClassCode("QA").subjectFaculty("CNTT").build();
    }

    private static ExamSlotConfig slot(int n, int duration, boolean enabled) {
        var time = List.of(LocalTime.of(7, 0), LocalTime.of(8, 45), LocalTime.of(10, 30), LocalTime.of(13, 0));
        return ExamSlotConfig.builder().slotNumber(n).startTime(time.get(n - 1)).durationMinutes(duration)
                .bufferMinutes(15).enabled(enabled).build();
    }

    private static String student(int index) {
        return "SV-SYNTH-" + index;
    }

    private static final class Fixture {
        final ExamScheduleRepository repo = mock(ExamScheduleRepository.class);
        final RoomRepository roomRepo = mock(RoomRepository.class);
        final SubjectRepository subjectRepo = mock(SubjectRepository.class);
        final InvigilatorRepository proctorRepo = mock(InvigilatorRepository.class);
        final LecturerBusyTimeRepository busyRepo = mock(LecturerBusyTimeRepository.class);
        final StudentEnrollmentRepository enrollmentRepo = mock(StudentEnrollmentRepository.class);
        final ExamTimeframeConfigRepository timeframeRepo = mock(ExamTimeframeConfigRepository.class);
        final List<Subject> subjects = new ArrayList<>();
        final List<StudentEnrollment> enrollments = new ArrayList<>();
        final List<Room> rooms = new ArrayList<>(List.of(room(11, "LAB", 20), room(22, "STANDARD", 60)));
        final List<Invigilator> proctors = new ArrayList<>(List.of(proctor(1, 3), proctor(2, 3), proctor(3, 16)));
        final List<LecturerBusyTime> busyTimes = new ArrayList<>();
        final List<ExamSlotConfig> slots = new ArrayList<>(List.of(slot(1, 90, true), slot(2, 90, true), slot(3, 90, true), slot(4, 90, true)));
        LocalDate last = DAY;
        Set<String> sameDepartmentFixtureCodes = Set.of("GT1", "GT2");

        Fixture(int demand) {
            subjects.add(Subject.builder().id(101L).subjectCode(COURSE).subjectName("Synthetic practical")
                    .faculty("CNTT").examFormat("COMPUTER_PRACTICE").responsibleDepartmentId(77L).specialRoomRequirement("LAB")
                    .expectedStudents(demand).defaultDuration(90).build());
            for (int i = 1; i <= demand; i++) enrollments.add(enrollment(COURSE, student(i), TERM, true));
        }

        com.ess.modules.solver.validator.AlgorithmResultDTO solve() {
            proctors.forEach(proctor -> proctor.setDepartmentId(
                    sameDepartmentFixtureCodes.contains(proctor.getTeacherCode()) ? 77L : 88L + proctor.getId()));
            var hc07 = new Hc07DepartmentPolicy();
            var validator = new HardConstraintValidator();
            validator.setHc07DepartmentPolicy(hc07);
            var solver = new ScheduleOptimizationService(repo, null, roomRepo, subjectRepo, proctorRepo, validator, null);
            solver.setLecturerBusyTimeRepository(busyRepo);
            solver.setStudentEnrollmentRepository(enrollmentRepo);
            solver.setExamTimeframeConfigRepository(timeframeRepo);

            when(roomRepo.findAll()).thenReturn(rooms);
            when(subjectRepo.findAll()).thenReturn(subjects);
            when(proctorRepo.findAll()).thenReturn(proctors);
            when(busyRepo.findAll()).thenReturn(busyTimes);
            when(enrollmentRepo.findAll()).thenReturn(enrollments);
            when(timeframeRepo.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                    .startDate(DAY).endDate(last).slots(slots).excludedDates(new TreeSet<>()).build()));
            when(repo.save(any(ExamSchedule.class))).thenAnswer(call -> {
                ExamSchedule draft = call.getArgument(0);
                draft.setId(9001L);
                return draft;
            });
            return solver.runHeuristicSolver("SYNTH-SPLIT", ScheduleRequestDTO.builder().academicTerm(TERM)
                    .startDate(DAY).endDate(last).solutionCount(1).populationSize(1).maxGenerations(1).build());
        }

        ExamSchedule saved() {
            ArgumentCaptor<ExamSchedule> capture = ArgumentCaptor.forClass(ExamSchedule.class);
            verify(repo).save(capture.capture());
            return capture.getValue();
        }
    }

    @Test
    void splitPlannerPropagatesTheJobDeadlineWithoutChangingTheExistingDuties() {
        var singleLab = room(11, "LAB", 20);
        var windows = List.of(new LabSplitPlanner.AvailableSlot(1, List.of(singleLab)),
                new LabSplitPlanner.AvailableSlot(2, List.of(singleLab)));
        var people = List.of(proctor(1, 3), proctor(2, 3));
        var roster = IntStream.rangeClosed(1, 21).mapToObj(i -> com.ess.modules.student.entity.Student.builder()
                .studentCode(student(i)).build()).toList();
        var existing = new java.util.HashMap<Long, Integer>(java.util.Map.of(1L, 1));
        var budgetChecks = new java.util.concurrent.atomic.AtomicInteger();

        var timeout = org.junit.jupiter.api.Assertions.assertThrows(com.ess.common.exception.BusinessException.class,
                () -> LabSplitPlanner.plan(windows, roster, 2, (student, slot) -> true,
                        (slot, used, duties) -> people.stream().filter(p -> !used.contains(p.getId())).toList(),
                        (first, second) -> true, existing, () -> {
                            if (budgetChecks.incrementAndGet() == 6) {
                                SolverJobCoordinator.requireJobBudget(System.nanoTime() - 1);
                            }
                        }));
        assertThat(timeout.getCode()).isEqualTo(408);
        assertThat(existing).containsExactlyEntriesOf(java.util.Map.of(1L, 1));
    }

}
