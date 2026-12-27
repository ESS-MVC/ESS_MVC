package com.ess.modules.constraint.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExamStaffingPolicyTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final Invigilator A = proctor(1L, 70L);
    private static final Invigilator B = proctor(2L, 70L);
    private static final Invigilator OTHER_DEPARTMENT = proctor(3L, 71L);

    @ParameterizedTest
    @ValueSource(strings = {"MULTIPLE_CHOICE", "MULTIPLE CHOICE", "Trắc nghiệm"})
    void exactOneProctorForMultipleChoiceRegardlessOfGeneralFlag(String format) {
        for (boolean general : List.of(true, false)) {
            var exam = subject(general, format, "Môn kiểm thử");
            assertThat(ExamStaffingPolicy.requiredProctors(exam)).isEqualTo(1);
            assertThat(types(exam, List.of(A))).isEmpty();
            assertThat(types(exam, List.of())).containsExactly("HC04_INVIGILATOR_COUNT");
            assertThat(types(exam, List.of(A, B))).containsExactly("HC04_INVIGILATOR_COUNT");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ESSAY", "Tự luận"})
    void essayNeedsExactlyTwoDifferentDepartmentsEvenForGeneralSubjects(String format) {
        for (boolean general : List.of(true, false)) {
            var exam = subject(general, format, "Môn kiểm thử");
            assertThat(ExamStaffingPolicy.requiredProctors(exam)).isEqualTo(2);
            assertThat(types(exam, List.of(A))).containsExactly("HC04_INVIGILATOR_COUNT");
            assertThat(types(exam, List.of(A, B))).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(types(exam, List.of(A, OTHER_DEPARTMENT))).isEmpty();
            assertThat(types(exam, List.of(A, proctor(4L, null)))).containsExactly(Hc07DepartmentPolicy.MISMATCH);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"THEORY", "Lý thuyết"})
    void unspecifiedLegacyTheoryCannotEnterANewTimetable(String format) {
        var legacy = subject(true, format, "Lý thuyết");
        assertThat(ExamStaffingPolicy.requiredProctors(legacy)).isEqualTo(2);
        assertThat(types(legacy, List.of(A, OTHER_DEPARTMENT))).containsExactly(ExamStaffingPolicy.UNSPECIFIED_FORMAT);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"UNKNOWN", "ORAL", "Vấn đáp", "PRACTICAL", "PRACTICE", "LAB", "COMPUTER_PRACTICE"})
    void unknownOrNonWrittenCannotRelaxStaffing(String format) {
        assertThat(ExamStaffingPolicy.requiredProctors(subject(true, format, "Đại cương"))).isEqualTo(2);
    }

    @Test
    void preservesTheLegacyPracticalNameFallbackButExplicitWrittenWins() {
        var legacy = subject(true, "THEORY", "Thực hành Tin học");
        var explicitEssay = subject(false, "ESSAY", "Lý thuyết phương pháp thực hành");
        assertThat(ExamStaffingPolicy.requiredProctors(legacy)).isEqualTo(2);
        assertThat(types(legacy, List.of(A, OTHER_DEPARTMENT))).contains(Hc07DepartmentPolicy.MISMATCH);
        assertThat(types(explicitEssay, List.of(A, OTHER_DEPARTMENT))).isEmpty();
    }

    @Test
    void strictHc07NeedsTwoDifferentInvigilatorsFromTheResponsibleDepartmentOnlyForPracticalAndOral() {
        for (String format : List.of("ORAL", "COMPUTER_PRACTICE")) {
            var subject = subject(true, format, "Tổng hợp");
            assertThat(types(subject, List.of(A, B))).isEmpty();
            assertThat(types(subject, List.of(A))).containsExactly("HC04_INVIGILATOR_COUNT");
            assertThat(types(subject, List.of(A, A))).contains("HC04_INVIGILATOR_COUNT");
            assertThat(types(subject, List.of(A, OTHER_DEPARTMENT))).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            subject.setResponsibleDepartmentId(null);
            assertThat(types(subject, List.of(A, B))).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
        }
    }

    @Test
    void dragValidatorUsesIdenticalStaffingForNonGeneralMultipleChoice() {
        var subject = subject(false, "MULTIPLE_CHOICE", "Chuyên ngành");
        var validator = validator();
        var valid = session(subject, List.of(A));
        var extra = session(subject, List.of(A, B));
        assertThat(validator.validateDragDrop(valid, DAY, 2, valid.getRoom(), List.of())).isEmpty();
        assertThat(validator.validateDragDrop(extra, DAY, 2, extra.getRoom(), List.of()))
                .extracting(Conflict::getConflictType).containsExactly("HC04_INVIGILATOR_COUNT");
    }

    private static Subject subject(boolean general, String format, String name) {
        return Subject.builder().subjectCode("HC04-SYN").subjectName(name).faculty("CNTT")
                .isGeneral(general).examFormat(format).responsibleDepartmentId(70L).build();
    }

    private static ExamSession session(Subject subject, List<Invigilator> invigilators) {
        return ExamSession.builder().id(101L).examDate(DAY).timeSlot(1).subject(subject)
                .room(Room.builder().id(1L).roomType("LAB").capacity(40).build())
                .durationMinutes(90).invigilators(invigilators).build();
    }

    private static HardConstraintValidator validator() {
        var policy = new Hc07DepartmentPolicy();

        var validator = new HardConstraintValidator();
        validator.setHc07DepartmentPolicy(policy);
        return validator;
    }

    private static List<String> types(Subject subject, List<Invigilator> invigilators) {
        return validator().validateAll9HardConstraints(List.of(session(subject, invigilators)), List.of(), true)
                .stream().map(Conflict::getConflictType).toList();
    }

    private static Invigilator proctor(Long id, Long department) {
        return Invigilator.builder().id(id).facultyId(1L).departmentId(department).isActive(true).build();
    }
}
