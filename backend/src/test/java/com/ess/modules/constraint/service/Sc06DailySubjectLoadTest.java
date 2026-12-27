package com.ess.modules.constraint.service;

import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ConstraintConfig;
import com.ess.modules.constraint.repository.ConstraintConfigRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Sc06DailySubjectLoadTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final String TERM = "QA-REGULAR";

    @Test
    void distinctRegularSubjectsPerStudentAndFacultyClassDoNotDoubleCountRoomSplitOrNonregularSubjects() {
        var evaluator = new SoftConstraintEvaluator();
        var enrollments = mock(StudentEnrollmentRepository.class);
        evaluator.setEnrollmentRepository(enrollments);
        when(enrollments.findBySemesterId(TERM)).thenReturn(List.of(
                enrollment("S1", "A", EnrollmentType.REGULAR),
                enrollment("S1", "B", EnrollmentType.REGULAR),
                enrollment("S2", "A", EnrollmentType.REGULAR),
                enrollment("S3", "C", EnrollmentType.REGULAR),
                enrollment("S1", "C", EnrollmentType.RETAKE),
                enrollment("S1", "D", EnrollmentType.ADVANCED),
                enrollment("S1", "E", EnrollmentType.COMPOSITE),
                enrollment("S4", "A", EnrollmentType.REGULAR),
                enrollment("S4", "B", EnrollmentType.REGULAR),
                enrollment("S6", "B", EnrollmentType.REGULAR)));

        var roster = List.of(
                session(1L, "A", DAY, reg(" s1 ", " IT ", "K46")),
                session(2L, "a", DAY, reg("S1", "it", "k46"), reg("S2", "IT", "K46")), // same subject split
                session(3L, "B", DAY, reg("S1", "IT", "K46")),
                session(4L, "C", DAY, reg("S3", "MATH", "K46"), reg("S1", "IT", "K46")),
                session(5L, "D", DAY, reg("S1", "IT", "K46")),
                session(6L, "E", DAY, reg("S1", "IT", "K46")),
                session(7L, "A", DAY, reg("S4", "IT", null)),
                session(8L, "B", DAY, reg("S4", "IT", "N/A"), reg("S5", "IT", "K46")),
                session(9L, "B", DAY.plusDays(1), reg("S6", "IT", "K46")));

        // S1 excess one; S4 excess one; IT/K46 excess one. MATH/K46 is a separate class.
        var score = evaluator.evaluate(roster, onlySc06(5));
        assertEquals(15, score.getBreakdownByConstraint().get("SC-06"), 0.001);
        assertEquals(15, score.getTotalPenalty(), 0.001);
        assertEquals(97, score.getFitnessScore(), 0.001);
        assertEquals(1, score.getSc06UnknownRegistrations());       // S5: no authoritative enrollment
        assertEquals(2, score.getSc06MissingClassRegistrations());  // S4: two known regular exams
        assertEquals(30, evaluator.evaluate(roster, onlySc06(10)).getTotalPenalty(), 0.001);
    }

    @Test
    void threeRegularDistinctSubjectsCreateTwoUnitsInEachStudentAndClassScope() {
        var evaluator = new SoftConstraintEvaluator();
        var enrollments = mock(StudentEnrollmentRepository.class);
        evaluator.setEnrollmentRepository(enrollments);
        when(enrollments.findBySemesterId(TERM)).thenReturn(List.of(
                enrollment("S1", "A", EnrollmentType.REGULAR), enrollment("S1", "B", EnrollmentType.REGULAR),
                enrollment("S1", "C", EnrollmentType.REGULAR)));

        var cases = new SoftPenaltyCaseCollector();
        var score = evaluator.evaluateWithCases(List.of(
                        session(1L, "A", DAY, reg("S1", "IT", "A")),
                        session(2L, "B", DAY, reg("S1", "IT", "A")),
                        session(3L, "C", DAY, reg("S1", "IT", "A"))),
                onlySc06(5), List.of(), ExamScoringCalendar.from(null), cases);
        assertEquals(20, score.getTotalPenalty(), 0.001); // two excess subjects x two scopes x 5
        assertEquals(2, cases.summary("SC-06").totalCases()); // one student/day and one class/day
    }

    @Test
    void missingOrAmbiguousEnrollmentIsNeutralAndNeverInferredFromStudentOrClass() {
        var evaluator = new SoftConstraintEvaluator();
        var enrollments = mock(StudentEnrollmentRepository.class);
        evaluator.setEnrollmentRepository(enrollments);
        when(enrollments.findBySemesterId(TERM)).thenReturn(List.of(
                enrollment("S1", "A", EnrollmentType.REGULAR), enrollment("S1", "A", EnrollmentType.RETAKE),
                enrollment("S1", "B", EnrollmentType.REGULAR)));
        var score = evaluator.evaluate(List.of(
                session(1L, "A", DAY, reg("S1", "IT", "K46")),
                session(2L, "B", DAY, reg("S1", "IT", "K46")),
                session(3L, "C", DAY, reg("S1", "IT", "K46"))), onlySc06(5));

        assertEquals(0, score.getTotalPenalty(), 0.001);
        assertEquals(2, score.getSc06UnknownRegistrations());
    }

    @Test
    void configurationReadExposesSc06DefaultWithoutInsertingAndSaveUpdatesOnlyRequestedCode() {
        var repository = mock(ConstraintConfigRepository.class);
        when(repository.findByIsHardFalseOrderByConstraintCodeAsc()).thenReturn(List.of(
                ConstraintConfig.builder().constraintCode("SC-01").isHard(false).isEnabled(true).penaltyWeight(8).build()));
        var configs = new ConstraintConfigService(repository);
        assertEquals(5, configs.getSoftWeightsMap().get("SC-06"));
        assertEquals(8, configs.getSoftWeightsMap().get("SC-01"));
        assertEquals(5, configs.getSoftConstraints().stream().filter(row -> "SC-06".equals(row.getConstraintCode()))
                .findFirst().orElseThrow().getPenaltyWeight());
        verify(repository, never()).save(any());

        when(repository.findByConstraintCode("SC-06")).thenReturn(Optional.empty());
        assertEquals(Map.of("SC-06", 9), configs.saveSoftWeights(Map.of("SC-06", 9)));
        var saved = ArgumentCaptor.forClass(ConstraintConfig.class);
        verify(repository).save(saved.capture());
        assertEquals("SC-06", saved.getValue().getConstraintCode());
        assertEquals(9, saved.getValue().getPenaltyWeight());
        assertFalse(saved.getValue().isHard());
        assertThrows(BusinessException.class, () -> configs.saveSoftWeights(Map.of("SC-06", 0)));
        assertThrows(BusinessException.class, () -> configs.saveSoftWeights(Map.of("SC-06", 11)));
        verify(repository, times(1)).save(any());
    }

    private Map<String, Integer> onlySc06(int weight) {
        return Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 0, "SC-06", weight);
    }

    private StudentRegistration reg(String student, String faculty, String group) {
        return StudentRegistration.builder().mssv(student).faculty(faculty).classGroup(group).build();
    }

    private StudentEnrollment enrollment(String student, String subject, EnrollmentType type) {
        return StudentEnrollment.builder().semesterId(TERM).studentCode(student).subjectCode(subject)
                .enrollmentType(type).isEligible(true).build();
    }

    private ExamSession session(Long id, String subject, LocalDate day, StudentRegistration... roster) {
        return ExamSession.builder().id(id).examSchedule(ExamSchedule.builder().academicTerm(TERM).build())
                .subject(Subject.builder().subjectCode(subject).build()).examDate(day).timeSlot(1).durationMinutes(60)
                .registrations(List.of(roster)).build();
    }
}
