package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PublicationEnrollmentCoverageTest {
    private static final String TERM = "2026-2027_HK1";

    @Test
    void matchesEligibleEnrollmentAndIgnoresUnselectedTermSubjectAndIneligibleRecords() {
        var sessions = List.of(session(" it-a ", " synthetic-s01 "));
        var enrollments = List.of(
                enrollment("iT-A", "Synthetic-S01", " 2026-2027_hk1 ", true),
                enrollment("IT-B", "S02", TERM, true),
                enrollment("IT-A", "S03", "2026-2027_HK2", true),
                enrollment("IT-A", "S04", TERM, false),
                enrollment("IT-A", null, TERM, true));

        assertDoesNotThrow(() -> PublicationEnrollmentCoverage.requireComplete(
                TERM, Set.of("IT-A"), sessions, enrollments));
    }

    @Test
    void keepsOrderedSubjectRollupAndCountsMissingStudentSubjectPairs() {
        var enrollments = List.of(
                enrollment("IT-B", "s01", TERM, true),
                enrollment(" it-a ", " S02 ", TERM, true),
                enrollment("it-b", "s03", TERM, true),
                enrollment("IT-A", "s04", TERM, true));
        var sessions = List.of(session("IT-A", "S04"));

        var conflict = assertThrows(BusinessException.class, () ->
                PublicationEnrollmentCoverage.requireComplete(TERM, Set.of(), sessions, enrollments));
        assertEquals(409, conflict.getCode());
        assertEquals("Không thể công bố lịch thi do thiếu 2 môn ([IT-B, IT-A])"
                + " với 3 lượt sinh viên đủ điều kiện chưa được xếp trong học kỳ " + TERM + ".",
                conflict.getMessage());
    }

    @Test
    void rejectsStaleSeatsWhenAllEligibleSeatsArePresent() {
        var sessions = List.of(session("IT-A", "S01"), session(" it-a ", " s02 "), session("IT-A", "S03"));
        var enrollments = List.of(
                enrollment("IT-A", "S01", TERM, true),
                enrollment(" iT-a ", "S02", " 2026-2027_hk1 ", false),
                enrollment("IT-A", "S03", "2026-2027_HK2", true));

        var conflict = assertThrows(BusinessException.class, () ->
                PublicationEnrollmentCoverage.requireComplete(TERM, Set.of("IT-A"), sessions, enrollments));
        assertEquals(409, conflict.getCode());
        assertEquals("Không thể công bố lịch thi do có 2 lượt sinh viên đã xếp nhưng không có đăng ký đủ điều kiện"
                + " trong học kỳ " + TERM + " cho các môn [IT-A].", conflict.getMessage());
    }

    @Test
    void rejectsRegistrationForSubjectWhoseOnlyEnrollmentIsIneligible() {
        var conflict = assertThrows(BusinessException.class, () -> PublicationEnrollmentCoverage.requireComplete(
                TERM, Set.of(), List.of(session("IT-A", "S01")), List.of(enrollment("IT-A", "S01", TERM, false))));
        assertEquals(409, conflict.getCode());
    }

    @Test
    void leavesLegacySubjectAndUnselectedScopeAlone() {
        var sessions = List.of(session("IT-A", "S01"), session("LEGACY", "S02"), session("OUTSIDE", "S04"));
        var enrollments = List.of(
                enrollment("IT-A", "S01", TERM, true),
                enrollment("LEGACY", "S03", "2026-2027_HK2", true),
                enrollment("OUTSIDE", "S05", TERM, true));

        assertDoesNotThrow(() -> PublicationEnrollmentCoverage.requireComplete(
                TERM, Set.of("IT-A", "LEGACY"), sessions, enrollments));
    }

    private static StudentEnrollment enrollment(String subject, String student, String term, boolean eligible) {
        return StudentEnrollment.builder().subjectCode(subject).studentCode(student)
                .semesterId(term).isEligible(eligible).build();
    }

    private static ExamSession session(String subject, String student) {
        return ExamSession.builder().subject(Subject.builder().subjectCode(subject).build())
                .registrations(List.of(StudentRegistration.builder().mssv(student).build())).build();
    }
}

