package com.ess.modules.constraint.service;

import java.util.Set;
import java.time.LocalTime;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.constraint.entity.ConstraintConfig;
import com.ess.modules.constraint.repository.ConstraintConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * ESS-182: Unit Tests cho công thức tính điểm phạt 5 Ràng buộc Mềm (SC-01..SC-05) và API trọng số 1..10.
 */
@ExtendWith(MockitoExtension.class)
class SoftConstraintEvaluatorTest {

    @Mock
    private ConstraintConfigRepository constraintConfigRepository;

    @InjectMocks
    private ConstraintConfigService constraintConfigService;

    private SoftConstraintEvaluator evaluator;

    @BeforeEach
    void setUp() {
        evaluator = new SoftConstraintEvaluator();
    }

    @Test
    @DisplayName("ESS-182: Trọng số ngoài khoảng 1..10 (0 hoặc 11) bị từ chối với BusinessException")
    void rejectOutOfRangeSoftWeights() {
        assertThrows(BusinessException.class, () -> constraintConfigService.saveSoftWeights(Map.of("SC-01", 0)));
        assertThrows(BusinessException.class, () -> constraintConfigService.saveSoftWeights(Map.of("SC-02", 11)));
    }

    @Test
    @DisplayName("ESS-182: Lưu trọng số hợp lệ 1..10 thành công")
    void saveValidSoftWeights() {
        when(constraintConfigRepository.findByConstraintCode(any())).thenReturn(Optional.empty());
        when(constraintConfigRepository.save(any(ConstraintConfig.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Integer> saved = constraintConfigService.saveSoftWeights(Map.of("SC-01", 10, "SC-02", 5));
        assertEquals(10, saved.get("SC-01"));
        assertEquals(5, saved.get("SC-02"));
    }

    @Test
    @DisplayName("ESS-182: Danh sách ca thi rỗng trả điểm Fitness 100 và phạt 0")
    void emptySessionsReturnPerfectScore() {
        SoftPenaltyReportDTO report = evaluator.evaluate(Collections.emptyList(), Map.of("SC-01", 8));
        assertEquals(0.0, report.getTotalPenalty());
        assertEquals(100.0, report.getFitnessScore());
    }

    @Test
    @DisplayName("ESS-182: SC-01 phạt sinh viên thi 2 môn trong cùng 1 ngày")
    void sc01PenalizesSameDayTwoExamsForStudent() {
        LocalDate d = LocalDate.of(2026, 12, 10);
        ExamSession s1 = ExamSession.builder().id(1L).examDate(d).timeSlot(1)
                .registrations(List.of(StudentRegistration.builder().mssv("SV01").fullName("An").build())).build();
        ExamSession s2 = ExamSession.builder().id(2L).examDate(d).timeSlot(2)
                .registrations(List.of(StudentRegistration.builder().mssv("SV01").fullName("An").build())).build();

        SoftPenaltyReportDTO low = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 1, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 0));
        SoftPenaltyReportDTO high = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 10, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 0));

        assertEquals(1.0, low.getBreakdownByConstraint().get("SC-01"));
        assertEquals(10.0, high.getBreakdownByConstraint().get("SC-01"));
        assertTrue(high.getTotalPenalty() > low.getTotalPenalty());
    }

    @Test
    @DisplayName("ESS-182: SC-02 phạt giảng viên coi quá 2 ca/ngày và độ lệch phân bổ")
    void sc02PenalizesOver2DutiesPerDay() {
        LocalDate d = LocalDate.of(2026, 12, 10);
        Invigilator gv1 = Invigilator.builder().id(1L).fullName("GV 1").build();
        Invigilator gv2 = Invigilator.builder().id(2L).fullName("GV 2").build();

        ExamSession s1 = ExamSession.builder().id(1L).examDate(d).timeSlot(1).invigilators(List.of(gv1)).build();
        ExamSession s2 = ExamSession.builder().id(2L).examDate(d).timeSlot(2).invigilators(List.of(gv1)).build();
        ExamSession s3 = ExamSession.builder().id(3L).examDate(d).timeSlot(3).invigilators(List.of(gv1, gv2)).build();

        SoftPenaltyReportDTO report = evaluator.evaluate(List.of(s1, s2, s3), Map.of("SC-01", 0, "SC-02", 5, "SC-03", 0, "SC-04", 0, "SC-05", 0));
        assertTrue(report.getBreakdownByConstraint().get("SC-02") > 0.0);
        assertFalse(report.getSuboptimalCases().isEmpty());
    }

    @Test
    @DisplayName("ESS-182: SC-03 phạt ngày trống ở giữa kỳ thi")
    void sc03PenalizesGapDaysInExamSpan() {
        ExamSession s1 = ExamSession.builder().id(1L).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).build();
        ExamSession s2 = ExamSession.builder().id(2L).examDate(LocalDate.of(2026, 12, 13)).timeSlot(1).build();

        SoftPenaltyReportDTO report = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 0, "SC-02", 0, "SC-03", 4, "SC-04", 0, "SC-05", 0));
        // 2 ngày trống (11, 12) * weight 4 = 8.0
        assertEquals(8.0, report.getBreakdownByConstraint().get("SC-03"));
    }

    @Test
    @DisplayName("ESS-182: SC-04 phạt môn Đại cương bị xếp ở nửa sau kỳ thi")
    void sc04PenalizesGeneralSubjectPlacedLate() {
        Subject gen = Subject.builder().id(1L).subjectCode("GEN1").subjectName("Triết học").isGeneral(true).build();
        Subject spec = Subject.builder().id(2L).subjectCode("IT1").subjectName("AI").isGeneral(false).targetWeek(1).build();
        ExamSession s1 = ExamSession.builder().id(1L).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).subject(spec).build();
        ExamSession s2 = ExamSession.builder().id(2L).examDate(LocalDate.of(2026, 12, 18)).timeSlot(1).subject(gen).build();

        SoftPenaltyReportDTO report = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 6, "SC-05", 0));
        assertTrue(report.getBreakdownByConstraint().get("SC-04") > 0.0);
    }

    @Test
    @DisplayName("ESS-182: SC-05 phòng lấp đầy 85% (trong chuẩn 80-95%) không bị phạt")
    void sc05OptimalRoomFillNoPenalty() {
        Room room = Room.builder().id(1L).roomCode("A101").capacity(20).build();
        List<StudentRegistration> regs = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            regs.add(StudentRegistration.builder().mssv("SV" + i).fullName("SV " + i).build());
        }
        ExamSession s = ExamSession.builder().id(1L).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).room(room).registrations(regs).build();

        SoftPenaltyReportDTO report = evaluator.evaluate(List.of(s), Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 10));
        assertEquals(0.0, report.getBreakdownByConstraint().get("SC-05"));
    }

    @Test
    @DisplayName("ESS-182: SC-05 phòng chỉ lấp đầy 20% bị phạt theo trọng số")
    void sc05UnderfilledRoomIsPenalized() {
        Room room = Room.builder().id(1L).roomCode("A101").capacity(50).build();
        List<StudentRegistration> regs = List.of(StudentRegistration.builder().mssv("SV1").fullName("An").build());
        ExamSession s = ExamSession.builder().id(1L).examDate(LocalDate.of(2026, 12, 10)).timeSlot(1).room(room).registrations(regs).build();

        SoftPenaltyReportDTO w1 = evaluator.evaluate(List.of(s), Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 2));
        SoftPenaltyReportDTO w10 = evaluator.evaluate(List.of(s), Map.of("SC-01", 0, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 10));
        assertTrue(w10.getBreakdownByConstraint().get("SC-05") > w1.getBreakdownByConstraint().get("SC-05"));
    }

    @Test
    @DisplayName("ESS-182: Tăng trọng số từ 1 lên 10 làm giảm Fitness Score tương ứng")
    void increasingWeightDecreasesFitnessScore() {
        LocalDate d = LocalDate.of(2026, 12, 10);
        ExamSession s1 = ExamSession.builder().id(1L).examDate(d).timeSlot(1)
                .registrations(List.of(StudentRegistration.builder().mssv("SV01").fullName("An").build())).build();
        ExamSession s2 = ExamSession.builder().id(2L).examDate(d).timeSlot(2)
                .registrations(List.of(StudentRegistration.builder().mssv("SV01").fullName("An").build())).build();

        SoftPenaltyReportDTO low = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 1, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 0));
        SoftPenaltyReportDTO high = evaluator.evaluate(List.of(s1, s2), Map.of("SC-01", 10, "SC-02", 0, "SC-03", 0, "SC-04", 0, "SC-05", 0));
        assertTrue(high.getFitnessScore() < low.getFitnessScore());
    }

    @Test
    void sc02IncludesUnassignedLecturersWithinTheirDepartment() {
        Invigilator first = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).isActive(true).build();
        Invigilator idle = Invigilator.builder().id(2L).facultyId(1L).departmentId(10L).isActive(true).build();
        Invigilator otherDepartment = Invigilator.builder().id(3L).facultyId(2L).departmentId(20L).isActive(true).build();
        Invigilator inactive = Invigilator.builder().id(4L).facultyId(1L).departmentId(10L).isActive(false).build();
        var session = ExamSession.builder().examDate(LocalDate.of(2026, 12, 10))
                .invigilators(List.of(first)).build();
        var report = evaluator.evaluate(List.of(session), Map.of("SC-02", 10),
                List.of(first, idle, otherDepartment, inactive));
        assertEquals(5.0, report.getBreakdownByConstraint().get("SC-02"));
        assertTrue(report.getSuboptimalCases().stream().anyMatch(note ->
                note.contains("Khoa 1 / Bộ môn 10") && note.contains("1 chưa được phân ca")));
    }

    @Test
    void srsDefaultsAreUsedOnlyForMissingWeightsAndPersistedOverridesStayIntact() {
        when(constraintConfigRepository.findByIsHardFalseOrderByConstraintCodeAsc()).thenReturn(List.of(
                ConstraintConfig.builder().constraintCode("SC-01").penaltyWeight(8).isEnabled(true).build(),
                ConstraintConfig.builder().constraintCode("SC-02").penaltyWeight(4).isEnabled(false).build()));
        assertEquals(Map.of("SC-01", 8, "SC-02", 0, "SC-03", 6, "SC-04", 7, "SC-05", 5, "SC-06", 5),
                constraintConfigService.getSoftWeightsMap());
        LocalDate day = LocalDate.of(2026, 12, 10);
        var first = studentExam(day, 1, 60);
        var second = studentExam(day, 2, 60);
        assertEquals(10.0, evaluator.evaluate(List.of(first, second), Map.of())
                .getBreakdownByConstraint().get("SC-01"));
    }

    @Test
    void sc01DoesNotPenalizeAnInterveningRestSlot() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        var registration = StudentRegistration.builder().mssv("SV01").build();
        var first = ExamSession.builder().examDate(day).timeSlot(1).registrations(List.of(registration)).build();
        var second = ExamSession.builder().examDate(day).timeSlot(3).registrations(List.of(registration)).build();
        assertEquals(0.0, evaluator.evaluate(List.of(first, second), Map.of("SC-01", 10))
                .getBreakdownByConstraint().get("SC-01"));
    }

    @Test
    void sc01PenalizesLastSlotFollowedByNextMorning() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        var registration = StudentRegistration.builder().mssv("SV01").build();
        var first = ExamSession.builder().examDate(day).timeSlot(4).registrations(List.of(registration)).build();
        var second = ExamSession.builder().examDate(day.plusDays(1)).timeSlot(1).registrations(List.of(registration)).build();
        assertEquals(10.0, evaluator.evaluate(List.of(first, second), Map.of("SC-01", 10))
                .getBreakdownByConstraint().get("SC-01"));
    }

    @Test
    void sc01CountsOnlyAnEnabledFullInterveningSlotWhenClocksAreKnown() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        var first = studentExam(day, 1, 60);
        var second = studentExam(day, 3, 60);
        var start = configuredSlot(1, 7, true);
        var rest = configuredSlot(2, 9, true);
        var end = configuredSlot(3, 13, true);
        var timeframe = ExamTimeframeConfig.builder().startDate(day).endDate(day.plusDays(1))
                .slots(List.of(start, rest, end)).build();
        assertEquals(0.0, evaluator.evaluate(List.of(first, second), Map.of("SC-01", 10),
                List.of(), ExamScoringCalendar.from(timeframe)).getBreakdownByConstraint().get("SC-01"));

        rest.setEnabled(false);
        var report = evaluator.evaluate(List.of(first, second), Map.of("SC-01", 10), List.of(),
                ExamScoringCalendar.from(timeframe));
        assertEquals(10.0, report.getBreakdownByConstraint().get("SC-01"));
        assertTrue(report.getSuboptimalCases().stream().anyMatch(note -> note.contains("300 phút")));
    }

    @Test
    void sc01AcceptsExactly24HoursWithoutAnInterveningExamSlotButPenalizes23Hours() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        var first = studentExam(day, 4, 60);
        var early = studentExam(day.plusDays(2), 1, 60);
        var timeframe = ExamTimeframeConfig.builder().startDate(day).endDate(day.plusDays(2))
                .excludedDates(Set.of(day.plusDays(1))).slots(List.of(
                        configuredSlot(4, 23, true), configuredSlot(1, 0, true))).build();
        var calendar = ExamScoringCalendar.from(timeframe);
        var fullDay = calendar.restBetween(first, early);
        assertEquals(1440, fullDay.minutes().intValue());
        assertTrue(fullDay.sufficient(), "A holiday supplies no available intervening ca, but 24h meets SC-01");
        assertEquals(0.0, evaluator.evaluate(List.of(first, early), Map.of("SC-01", 10),
                List.of(), calendar).getBreakdownByConstraint().get("SC-01"));

        timeframe.setExcludedDates(Set.of());
        timeframe.setSlots(List.of(configuredSlot(4, 23, true)));
        calendar = ExamScoringCalendar.from(timeframe);
        var lateNextDay = studentExam(day.plusDays(1), 4, 60);
        var shortRest = calendar.restBetween(first, lateNextDay);
        assertEquals(1380, shortRest.minutes().intValue());
        assertFalse(shortRest.sufficient());
        assertEquals(10.0, evaluator.evaluate(List.of(first, lateNextDay), Map.of("SC-01", 10),
                List.of(), calendar).getBreakdownByConstraint().get("SC-01"));
    }

    private static ExamSession studentExam(LocalDate date, int slot, int duration) {
        return ExamSession.builder().examDate(date).timeSlot(slot).durationMinutes(duration)
                .registrations(List.of(StudentRegistration.builder().mssv("SV-58").build())).build();
    }

    private static ExamSlotConfig configuredSlot(int slot, int startHour, boolean enabled) {
        return ExamSlotConfig.builder().slotNumber(slot).startTime(LocalTime.of(startHour, 0))
                .durationMinutes(60).enabled(enabled).build();
    }

    @Test
    void sc04UsesSixEligibleDaysAndConfiguredStartEvenForOneSession() {
        LocalDate monday = LocalDate.of(2026, 12, 7);
        var calendar = ExamScoringCalendar.from(ExamTimeframeConfig.builder()
                .startDate(monday).endDate(monday.plusDays(16)).excludedDates(Set.of(monday.plusDays(1))).build());
        var parent = ExamSchedule.builder().startDate(monday).build();
        var general = Subject.builder().subjectCode("GEN58").isGeneral(true).build();
        var exam = ExamSession.builder().examSchedule(parent).subject(general).examDate(monday.plusDays(7)).build();
        assertEquals(0.0, evaluator.evaluate(List.of(exam), Map.of(), List.of(), calendar)
                .getBreakdownByConstraint().get("SC-04"), "Monday after a Sunday and holiday is the sixth eligible day");
        exam.setExamDate(monday.plusDays(8));
        var misplaced = evaluator.evaluate(List.of(exam), Map.of(), List.of(), calendar);
        assertEquals(3.5, misplaced.getBreakdownByConstraint().get("SC-04"));
        assertTrue(misplaced.getSuboptimalCases().stream().anyMatch(note ->
                note.contains("GEN58") && note.contains("tuần 2") && note.contains("ưu tiên tuần 1")));

        general.setTargetWeek(2);
        assertEquals(0.0, evaluator.evaluate(List.of(exam), Map.of(), List.of(), calendar)
                .getBreakdownByConstraint().get("SC-04"));
    }

}
