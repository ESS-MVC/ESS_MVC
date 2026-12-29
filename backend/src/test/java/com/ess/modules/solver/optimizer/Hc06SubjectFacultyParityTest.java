package com.ess.modules.solver.optimizer;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.lecturer.service.FacultyNameResolver;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class Hc06SubjectFacultyParityTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final Subject ENGLISH = Subject.builder().subjectCode("SYN-TA1").subjectName("Tiếng Anh 1")
            .isGeneral(true).examFormat("MULTIPLE_CHOICE").defaultDuration(90).build();
    private static final Room ROOM = Room.builder().id(1L).roomType("STANDARD").capacity(40).build();
    private static final Invigilator CORRECT_ONE = proctor(1L, 5L);
    private static final Invigilator CORRECT_TWO = proctor(2L, 5L);
    private static final Invigilator UNKNOWN = proctor(3L, null);
    private static final Invigilator WRONG = proctor(4L, 1L);
    private static final String HC06 = "HC06_FACULTY_MISMATCH";

    @Test
    void dragAndPublicationValidationRejectARequiredFacultyThatCannotBeVerified() {
        var validator = new HardConstraintValidator();
        var unverified = session(ENGLISH, UNKNOWN);
        for (var conflicts : List.of(validator.validateAll9HardConstraints(List.of(unverified), List.of(), true),
                validator.validateDragDrop(unverified, DAY, 1, ROOM, List.of()))) {
            assertEquals(List.of(HC06), types(conflicts));
            assertTrue(conflicts.getFirst().getDescription().contains("Chưa xác minh được Khoa"));
        }
        assertEquals(List.of(HC06), types(validator.validateAll9HardConstraints(
                List.of(session(ENGLISH, WRONG)), List.of(), true)));
        assertEquals(List.of("HC04_INVIGILATOR_COUNT", HC06), types(validator.validateAll9HardConstraints(
                List.of(session(ENGLISH, CORRECT_ONE, WRONG)), List.of(), true)));
        assertTrue(validator.validateAll9HardConstraints(
                List.of(session(ENGLISH, CORRECT_ONE)), List.of(), true).isEmpty());
    }

    @Test
    void solverAndReplacementOnlyChooseVerifiedFacultyForKnownGeneralSubject() {
        var validator = new HardConstraintValidator();
        var solver = new ScheduleOptimizationService(null, null, null, null, null, validator, null);
        var chosen = solver.pickInvigilators(ENGLISH, List.of(UNKNOWN, WRONG, CORRECT_ONE, CORRECT_TWO),
                DAY, 1, Set.of(), List.of(), Map.of(), Set.of());
        assertEquals(List.of(1L), chosen.stream().map(Invigilator::getId).toList());
        assertTrue(solver.pickInvigilators(ENGLISH, List.of(UNKNOWN, WRONG),
                DAY, 1, Set.of(), List.of(), Map.of(), Set.of()).isEmpty());

        var replacements = new ReplacementCandidateService(mock(InvigilatorRepository.class),
                mock(ExamSessionRepository.class), mock(WithdrawRequestRepository.class),
                mock(LecturerBusyTimeRepository.class), new FacultyNameResolver(mock(FacultyRepository.class)));
        var scheduled = session(ENGLISH, CORRECT_ONE);
        assertFalse(replacements.isEligibleForSession(UNKNOWN, scheduled, CORRECT_ONE));
        assertFalse(replacements.isEligibleForSession(WRONG, scheduled, CORRECT_ONE));
        assertTrue(replacements.isEligibleForSession(proctor(5L, 5L), scheduled, CORRECT_ONE));
    }

    @Test
    void noResponsibleFacultyFailsClosedWithoutInferringOwnership() {
        var validator = new HardConstraintValidator();
        var theory = Subject.builder().subjectCode("SYN-UNRESOLVED").subjectName("Synthetic course")
                .faculty("Chung").isGeneral(true).examFormat("MULTIPLE_CHOICE").defaultDuration(90).build();
        var session = session(theory, UNKNOWN);
        assertEquals(List.of("HC06_FACULTY_UNRESOLVED"),
                types(validator.validateAll9HardConstraints(List.of(session), List.of(), true)));
        var solver = new ScheduleOptimizationService(null, null, null, null, null, validator, null);
        assertTrue(solver.pickInvigilators(theory, List.of(UNKNOWN, CORRECT_ONE),
                DAY, 1, Set.of(), List.of(), Map.of(), Set.of()).isEmpty());
        assertEquals(List.of("HC06_FACULTY_UNRESOLVED"),
                types(validator.validateDragDrop(session, DAY, 1, ROOM, List.of())));
    }

    private static Invigilator proctor(Long id, Long facultyId) {
        return Invigilator.builder().id(id).facultyId(facultyId).isActive(true).build();
    }

    private static ExamSession session(Subject subject, Invigilator... invigilators) {
        return ExamSession.builder().id(11L).examDate(DAY).timeSlot(1).durationMinutes(90).subject(subject)
                .room(ROOM).invigilators(List.of(invigilators)).build();
    }

    private static List<String> types(List<Conflict> conflicts) {
        return conflicts.stream().map(Conflict::getConflictType).toList();
    }

    @Test
    void ordinaryGeneralUsesSubjectFacultyNotOrganizingFacultyInEveryMode() {
        var ordinary = Subject.builder().subjectCode("SYN-GENERAL").subjectName("Synthetic general")
                .faculty("Ngoại ngữ").isGeneral(true).examFormat("MULTIPLE_CHOICE").defaultDuration(90).build();
        var validator = new HardConstraintValidator();
        var one = session(ordinary, WRONG);
        one.setOrganizingFacultyIdSnapshot(1L);
        assertTrue(types(validator.validateAll9HardConstraints(List.of(one), List.of(), true)).contains(HC06));
        assertTrue(validator.validateAll9HardConstraints(List.of(session(ordinary, CORRECT_ONE)), List.of(), true).isEmpty());

        var two = session(ordinary, CORRECT_ONE, WRONG);
        two.setExamSchedule(com.ess.modules.schedule.entity.ExamSchedule.builder().policyVersion(3).build());
        assertTrue(types(validator.validateAll9HardConstraints(List.of(two), List.of(), true)).contains(HC06));
        two.setInvigilators(List.of(CORRECT_ONE, CORRECT_TWO));
        assertFalse(types(validator.validateAll9HardConstraints(List.of(two), List.of(), true)).contains(HC06));

        var solver = new ScheduleOptimizationService(null, null, null, null, null, validator, null);
        assertEquals(List.of(CORRECT_ONE.getId()), solver.pickInvigilators(ordinary,
                List.of(WRONG, CORRECT_ONE), DAY, 1, Set.of(), List.of(), Map.of(), Set.of())
                .stream().map(Invigilator::getId).toList());
    }

    @Test
    void replacementSuggestionCannotKeepWrongFacultyPeerInEssayRoster() {
        var ordinary = Subject.builder().subjectCode("SYN-ESSAY").subjectName("Synthetic general")
                .faculty("Ngoại ngữ").isGeneral(true).examFormat("ESSAY").defaultDuration(90).build();
        var original = Invigilator.builder().id(10L).facultyId(5L).departmentId(10L).isActive(true).build();
        var wrongPeer = Invigilator.builder().id(11L).facultyId(1L).departmentId(20L).isActive(true).build();
        var correctPeer = Invigilator.builder().id(12L).facultyId(5L).departmentId(20L).isActive(true).build();
        var candidate = Invigilator.builder().id(13L).facultyId(5L).departmentId(10L).isActive(true).build();
        var service = new ReplacementCandidateService(mock(InvigilatorRepository.class),
                mock(ExamSessionRepository.class), mock(WithdrawRequestRepository.class),
                mock(LecturerBusyTimeRepository.class), new FacultyNameResolver(mock(FacultyRepository.class)));
        assertFalse(service.isEligibleForSession(candidate, session(ordinary, original, wrongPeer), original));
        assertTrue(service.isEligibleForSession(candidate, session(ordinary, original, correctPeer), original));
    }

}
