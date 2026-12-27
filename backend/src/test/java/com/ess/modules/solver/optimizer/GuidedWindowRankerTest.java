package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.service.DailySubjectLoad;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.TimeframePolicy;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GuidedWindowRankerTest {
    private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

    @Test
    void sharedStudentPrefersFullRestAfterAnEarlierGeneratedExamButKeepsAllWindows() {
        var subject = Subject.builder().isGeneral(true).defaultDuration(60).build();
        var adjacent = window(MONDAY, 2, 10);
        var restful = window(MONDAY, 3, 13);
        var ranked = GuidedWindowRanker.order(List.of(adjacent, restful), subject, Set.of("S1"),
                List.of(prior(MONDAY, 1, "S1")), calendar(), Map.of(MONDAY, 1), 8, 6, () -> {});

        assertEquals(List.of(restful, adjacent), ranked);
    }

    @Test
    void sharedStudentAlsoUsesAnAlreadyPlacedLaterExamWhenFindingRest() {
        var subject = Subject.builder().defaultDuration(60).build();
        var adjacent = window(MONDAY, 2, 10);
        var restful = window(MONDAY, 1, 8);
        var ranked = GuidedWindowRanker.order(List.of(adjacent, restful), subject, Set.of("S1"),
                List.of(prior(MONDAY, 3, "S1")), calendar(), Map.of(MONDAY, 1), 8, 0, () -> {});

        assertEquals(List.of(restful, adjacent), ranked);
    }

    @Test
    void clusterPreferenceRespectsDefaultAndExplicitWeekButNeverDropsFallbacks() {
        var weekOne = window(MONDAY, 1, 8);
        var weekTwo = window(MONDAY.plusDays(7), 1, 8);
        var weeks = Map.of(weekOne.date(), 1, weekTwo.date(), 2);
        var specialist = Subject.builder().isGeneral(false).defaultDuration(60).build();
        var general = Subject.builder().isGeneral(true).defaultDuration(60).build();
        var explicitlyWeekTwo = Subject.builder().isGeneral(true).defaultDuration(60).targetWeek(2).build();

        assertEquals(List.of(weekTwo, weekOne), GuidedWindowRanker.order(List.of(weekOne, weekTwo),
                specialist, Set.of(), List.of(), calendar(), weeks, 0, 6, () -> {}));
        assertEquals(List.of(weekOne, weekTwo), GuidedWindowRanker.order(List.of(weekTwo, weekOne),
                general, Set.of(), List.of(), calendar(), weeks, 0, 6, () -> {}));
        assertEquals(List.of(weekTwo, weekOne), GuidedWindowRanker.order(List.of(weekOne, weekTwo),
                explicitlyWeekTwo, Set.of(), List.of(), calendar(), weeks, 0, 6, () -> {}));
        assertEquals(List.of(weekOne, weekTwo), GuidedWindowRanker.order(List.of(weekOne, weekTwo),
                specialist, Set.of(), List.of(), calendar(), weeks, 0, 0, () -> {}));
    }

    @Test
    void unrelatedStudentDoesNotAlterPreferenceOrOriginalOrderOnTies() {
        var first = window(MONDAY, 2, 10);
        var other = window(MONDAY, 3, 13);
        var subject = Subject.builder().isGeneral(true).defaultDuration(60).build();
        assertEquals(List.of(first, other), GuidedWindowRanker.order(List.of(first, other), subject,
                Set.of("S2"), List.of(prior(MONDAY, 1, "S1")), calendar(), Map.of(MONDAY, 1), 8, 6, () -> {}));
    }

    @Test
    void optionalCapIsHandledInternallyBeforeQueriesButActualJobRejectionPropagates() {
        var service = service();
        assertTrue(service.planGuided(null, System.nanoTime() - 1, () -> fail("Optional deadline elapsed")).isEmpty());
        var fail = new BusinessException(408, "Job timeout");
        assertSame(fail, assertThrows(BusinessException.class, () ->
                service.planGuided(null, System.nanoTime() + TimeUnit.SECONDS.toNanos(30), () -> { throw fail; })));
    }

    @Test
    void newPlanningRejectsRetiredLegacySlotDurationsAndBuffers() {
        var frame = ExamTimeframeConfig.builder().startDate(MONDAY).endDate(MONDAY)
                .slots(List.of(slot(1, 7, 20, 15), slot(2, 9, 60, 10),
                        slot(3, 13, 90, 20), slot(4, 16, 60, 35))).build();
        var request = ScheduleRequestDTO.builder().startDate(MONDAY).endDate(MONDAY).build();

        assertEquals(List.of(3), service().windows(request, frame).stream()
                .map(SectionCandidatePlanner.Window::slot).toList());
    }

    @Test
    void guidancePrefersOtherDayForRegularStudentAndClassButDoesNotPenalizeRetake() {
        var first = window(MONDAY, 3, 13);
        var other = window(MONDAY.plusDays(1), 1, 8);
        var nextSubject = Subject.builder().subjectCode("NEXT").defaultDuration(60).build();
        var earlier = ExamSession.builder().subject(Subject.builder().subjectCode("PREV").build())
                .examSchedule(ExamSchedule.builder().academicTerm("QA-REG").build())
                .examDate(MONDAY).timeSlot(1).durationMinutes(60)
                .registrations(List.of(StudentRegistration.builder().mssv("S1").faculty("IT").classGroup("A").build()))
                .build();
        var index = DailySubjectLoad.Classification.from(List.of(StudentEnrollment.builder()
                .semesterId("QA-REG").studentCode("S1").subjectCode("PREV").enrollmentType(EnrollmentType.REGULAR).build()));
        var daily = DailySubjectLoad.from(List.of(earlier), index);
        var key = DailySubjectLoad.administrativeClass(" it ", "a");
        var ordered = GuidedWindowRanker.order(List.of(first, other), nextSubject, Set.of("S1"), List.of(earlier),
                calendar(), Map.of(), 0, 0, daily, Set.of("S1"), Set.of(key), 5, () -> {});

        assertEquals(List.of(other, first), ordered);
        assertEquals(List.of(first, other), GuidedWindowRanker.order(List.of(first, other), nextSubject, Set.of("S1"),
                List.of(earlier), calendar(), Map.of(), 0, 0, daily, Set.of(), Set.of(), 5, () -> {}));
    }

    private SectionAwarePlanningService service() {
        return new SectionAwarePlanningService(null, null, null, null, null, null, null, null,
                null, null, null, null, null, new TimeframePolicy(), null, null);
    }

    private SectionCandidatePlanner.Window window(LocalDate day, int slot, int hour) {
        return new SectionCandidatePlanner.Window(day, slot, LocalTime.of(hour, 0), 60, 15);
    }

    private ExamSession prior(LocalDate day, int slot, String student) {
        return ExamSession.builder().examDate(day).timeSlot(slot).durationMinutes(60)
                .registrations(List.of(StudentRegistration.builder().mssv(student).build())).build();
    }

    private ExamScoringCalendar calendar() {
        return ExamScoringCalendar.from(ExamTimeframeConfig.builder().startDate(MONDAY).endDate(MONDAY.plusDays(14))
                .slots(List.of(slot(1, 8, 60, 15), slot(2, 10, 60, 15), slot(3, 13, 60, 15))).build());
    }

    private ExamSlotConfig slot(int number, int hour, int minutes, int buffer) {
        return ExamSlotConfig.builder().slotNumber(number).startTime(LocalTime.of(hour, 0))
                .enabled(true).durationMinutes(minutes).bufferMinutes(buffer).build();
    }
}
