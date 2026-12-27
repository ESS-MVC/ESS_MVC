package com.ess.modules.constraint.service;

import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CoreSoftConstraintOracleTest {
    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);
    private static final List<String> ALL_SC = List.of("SC-01", "SC-02", "SC-03", "SC-04", "SC-05", "SC-06");
    private final SoftConstraintEvaluator evaluator = new SoftConstraintEvaluator();

    @Test
    void sc01OneStudentCostsOneWeightForAdjacentExamsButZeroForAFullRestSlot() {
        var first = session(MONDAY, 1, "S1");
        var adjacent = session(MONDAY, 2, "S1");
        var spaced = session(MONDAY, 3, "S1");
        var calendar = calendar(Set.of());

        assertScore("SC-01", 6, evaluate("SC-01", 6, List.of(adjacent, first), List.of(), calendar));
        assertScore("SC-01", 0, evaluate("SC-01", 6, List.of(first, spaced), List.of(), calendar));
        assertScore("SC-01", 10, evaluate("SC-01", 10, List.of(first, adjacent), List.of(), calendar));
        assertScore("SC-01", 0, evaluate("SC-01", 6, List.of(first), List.of(), calendar));
    }

    @Test
    void sc02RawGroupStandardDeviationPlusDailyOverageHandlesUnequalQuotasAndZeroLoad() {
        var a = Invigilator.builder().id(1L).facultyId(1L).departmentId(11L).maxDutySlots(3).isActive(true).build();
        var b = Invigilator.builder().id(2L).facultyId(1L).departmentId(11L).maxDutySlots(9).isActive(true).build();
        var other = Invigilator.builder().id(3L).facultyId(1L).departmentId(12L).maxDutySlots(4).isActive(true).build();
        var inactive = Invigilator.builder().id(4L).facultyId(1L).departmentId(11L).isActive(false).build();
        var sessions = List.of(withTeacher(MONDAY, 1, a), withTeacher(MONDAY, 2, a),
                withTeacher(MONDAY, 3, a), withTeacher(MONDAY.plusDays(1), 1, b));
        var roster = List.of(a, b, other, inactive);
        // Population sigma([3,1]) = 1, plus one excess duty on Monday. Quota is not an input to SC.
        assertScore("SC-02", 8, evaluate("SC-02", 4, sessions, roster, calendar(Set.of())));
        assertScore("SC-02", 2, evaluate("SC-02", 1, sessions, roster, calendar(Set.of())));
        // Two same-department duties assigned to one person vs an active unassigned peer: sigma([2,0])=1.
        assertScore("SC-02", 4, evaluate("SC-02", 4, sessions.subList(0, 2), roster, calendar(Set.of())));
        assertScore("SC-02", 0, evaluate("SC-02", 4, List.of(sessions.getFirst()), List.of(a), calendar(Set.of())));
    }

    @Test
    void sc03CountsDistinctGapDatesNotTheNumberOfSessions() {
        var first = session(MONDAY, 1, "S1");
        var sameDay = session(MONDAY, 2, "S2");
        var last = session(MONDAY.plusDays(3), 1, "S3");
        // Monday through Thursday spans four calendar days; only two distinct days have exams.
        assertScore("SC-03", 12, evaluate("SC-03", 6, List.of(last, sameDay, first), List.of(), calendar(Set.of())));
        assertScore("SC-03", 0, evaluate("SC-03", 6, List.of(first, sameDay), List.of(), calendar(Set.of())));
    }

    @Test
    void sc04SixEligibleDatesExcludeHolidayAndSundayAndExplicitWeekOverridesCourseGroup() {
        var calendar = calendar(Set.of(MONDAY.plusDays(2)));
        var specialistTooEarly = subjectSession(MONDAY.plusDays(7), false, null); // Sixth eligible date.
        var generalTooLate = subjectSession(MONDAY.plusDays(8), true, null);      // First date of week 2.
        var explicitWeekTwo = subjectSession(MONDAY.plusDays(8), true, 2);
        var correctGeneral = subjectSession(MONDAY.plusDays(7), true, null);
        var correctSpecialist = subjectSession(MONDAY.plusDays(8), false, null);

        assertScore("SC-04", 8, evaluate("SC-04", 8,
                List.of(specialistTooEarly, generalTooLate, explicitWeekTwo), List.of(), calendar));
        assertScore("SC-04", 0, evaluate("SC-04", 8,
                List.of(correctGeneral, correctSpecialist, explicitWeekTwo), List.of(), calendar));
        assertScore("SC-04", 1, evaluate("SC-04", 1,
                List.of(specialistTooEarly, generalTooLate), List.of(), calendar));
    }

    @Test
    void sc05FillIntervalIncludesBothEdgesAndHasTheSamePenaltyOnEitherSide() {
        var calendar = calendar(Set.of());
        assertScore("SC-05", 0, evaluate("SC-05", 10, List.of(fill(16), fill(19)), List.of(), calendar));
        assertScore("SC-05", 5, evaluate("SC-05", 10, List.of(fill(15)), List.of(), calendar));
        assertScore("SC-05", 5, evaluate("SC-05", 10, List.of(fill(20)), List.of(), calendar));
        assertScore("SC-05", 1, evaluate("SC-05", 1, List.of(fill(15), fill(20)), List.of(), calendar));
        assertScore("SC-05", 0, evaluate("SC-05", 10, List.of(fill(0)), List.of(), calendar));
    }

    @Test
    void emptyScheduleHasFiveZeroPenaltiesAndNoManufacturedViolation() {
        var score = evaluator.evaluate(List.of(), Map.of(), List.of(), calendar(Set.of()));
        assertEquals(6, score.getBreakdownByConstraint().size());
        assertEquals(0, score.getTotalPenalty(), 0.001);
        assertEquals(100, score.getFitnessScore(), 0.001);
    }

    private SoftPenaltyReportDTO evaluate(String code, int weight, List<ExamSession> sessions, List<Invigilator> roster,
            ExamScoringCalendar calendar) {
        var weights = new HashMap<String, Integer>();
        ALL_SC.forEach(sc -> weights.put(sc, sc.equals(code) ? weight : 0));
        return evaluator.evaluate(sessions, weights, roster, calendar);
    }

    private void assertScore(String code, double expected, SoftPenaltyReportDTO score) {
        assertEquals(expected, score.getBreakdownByConstraint().get(code), 0.001, code);
        assertEquals(expected, score.getTotalPenalty(), 0.001, code);
        assertEquals(100.0 - expected / 5.0, score.getFitnessScore(), 0.001, code);
    }

    private ExamScoringCalendar calendar(Set<LocalDate> holidays) {
        return ExamScoringCalendar.from(ExamTimeframeConfig.builder().startDate(MONDAY).endDate(MONDAY.plusDays(14))
                .excludedDates(holidays)
                .slots(List.of(slot(1, 8), slot(2, 10), slot(3, 13)))
                .build());
    }

    private ExamSlotConfig slot(int number, int hour) {
        return ExamSlotConfig.builder().slotNumber(number).startTime(LocalTime.of(hour, 0))
                .enabled(true).durationMinutes(60).build();
    }

    private ExamSession session(LocalDate date, int slot, String studentCode) {
        return ExamSession.builder().examDate(date).timeSlot(slot).durationMinutes(60)
                .registrations(List.of(StudentRegistration.builder().mssv(studentCode).build())).build();
    }

    private ExamSession withTeacher(LocalDate date, int slot, Invigilator teacher) {
        return ExamSession.builder().examDate(date).timeSlot(slot).durationMinutes(60).invigilators(List.of(teacher)).build();
    }

    private ExamSession subjectSession(LocalDate date, boolean general, Integer target) {
        return ExamSession.builder().examDate(date).timeSlot(1).durationMinutes(60)
                .examSchedule(ExamSchedule.builder().startDate(MONDAY).build())
                .subject(Subject.builder().subjectCode("TEST").isGeneral(general).targetWeek(target).build())
                .build();
    }

    private ExamSession fill(int used) {
        return ExamSession.builder().examDate(MONDAY).timeSlot(1).durationMinutes(60)
                .room(Room.builder().roomCode("R20").capacity(20).build())
                .registrations(IntStream.range(0, used)
                        .mapToObj(i -> StudentRegistration.builder().mssv("ST" + i).build()).toList())
                .build();
    }
}
