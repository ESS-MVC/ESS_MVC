package com.ess.modules.solver.validator;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedFacultyUnknownPeerRegressionTest {
    private static final Subject ENGLISH_1 = Subject.builder().subjectName("Tieng Anh 1")
            .isGeneral(true).examFormat("THEORY").build();
    private static final Subject PRACTICAL = Subject.builder().subjectCode("SYN-HC07-PAIR").responsibleDepartmentId(10L).subjectName("Thuc hanh mang")
            .faculty("CNTT").examFormat("COMPUTER_PRACTICE").build();

    @Test
    void knownWrongFacultyCannotBeMaskedByAnUnknownPeerInEitherOrder() {
        Invigilator wrong = teacher(1L, 1L, 10L);
        Invigilator unknown = teacher(2L, null, 10L);
        assertFalse(SubjectPolicy.matchesPair(ENGLISH_1, wrong, unknown));
        assertFalse(SubjectPolicy.matchesPair(ENGLISH_1, unknown, wrong));
    }

    @Test
    void aKnownMatchingPeerCannotMakeAnUnverifiedFacultyEligibleForEnglishOne() {
        Invigilator right = teacher(1L, 5L, 10L);
        Invigilator unknown = teacher(2L, null, 10L);
        assertFalse(SubjectPolicy.matchesPair(ENGLISH_1, right, unknown));
        assertFalse(SubjectPolicy.matchesPair(ENGLISH_1, unknown, right));
        assertTrue(SubjectPolicy.matchesPair(ENGLISH_1, right, teacher(3L, 5L, 10L)));
    }

    @Test
    void validatorReportsKnownPracticalFacultyConflictSeparatelyFromDepartment() {
        var conflicts = validate(PRACTICAL, teacher(1L, 2L, 10L), teacher(2L, null, 10L));
        assertTrue(conflicts.contains("HC06_FACULTY_MISMATCH"));
        assertFalse(conflicts.contains("HC07_DEPARTMENT_MISMATCH"));
    }

    @Test
    void validatorReportsBothHardConstraintsWhenBothHaveObservedViolations() {
        var conflicts = validate(PRACTICAL, teacher(1L, 2L, 10L), teacher(2L, 1L, 20L));
        assertTrue(conflicts.contains("HC06_FACULTY_MISMATCH"));
        assertTrue(conflicts.contains("HC07_DEPARTMENT_MISMATCH"));
    }

    @Test
    void sameFacultyDoesNotHideUnequalKnownDepartments() {
        var conflicts = validate(PRACTICAL, teacher(1L, 1L, 10L), teacher(2L, 1L, 20L));
        assertFalse(conflicts.contains("HC06_FACULTY_MISMATCH"));
        assertTrue(conflicts.contains("HC07_DEPARTMENT_MISMATCH"));
    }

    private static List<String> validate(Subject subject, Invigilator a, Invigilator b) {
        ExamSession session = ExamSession.builder().id(1L).subject(subject)
                .examDate(LocalDate.of(2027, 1, 4)).timeSlot(1)
                .invigilators(List.of(a, b)).build();
        var hc07 = new Hc07DepartmentPolicy();

        var validator = new HardConstraintValidator();
        validator.setHc07DepartmentPolicy(hc07);
        return validator.validateAll9HardConstraints(List.of(session), List.of(), true)
                .stream().map(Conflict::getConflictType).toList();
    }

    private static Invigilator teacher(Long id, Long faculty, Long department) {
        return Invigilator.builder().id(id).facultyId(faculty).departmentId(department).build();
    }
}

