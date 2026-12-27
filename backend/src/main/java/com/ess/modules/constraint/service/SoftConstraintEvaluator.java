package com.ess.modules.constraint.service;

import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Bộ chấm điểm phạt SC-01..SC-05 theo SRS và SC-06 bổ sung đã thống nhất riêng cho MVC.
 */
@Component
public class SoftConstraintEvaluator {

    private StudentEnrollmentRepository enrollments;

    @Autowired
    public void setEnrollmentRepository(StudentEnrollmentRepository enrollments) {
        this.enrollments = enrollments;
    }

    private DailySubjectLoad.Classification readClassification(List<ExamSession> sessions) {
        if (enrollments == null || sessions == null) return DailySubjectLoad.Classification.from(List.of());
        var terms = new LinkedHashSet<String>();
        for (var exam : sessions) {
            if (exam != null && exam.getExamSchedule() != null && exam.getExamSchedule().getAcademicTerm() != null)
                terms.add(exam.getExamSchedule().getAcademicTerm());
        }
        var current = new ArrayList<com.ess.modules.student.entity.StudentEnrollment>();
        for (String term : terms) current.addAll(enrollments.findBySemesterId(term));
        return DailySubjectLoad.Classification.from(current);
    }

    public SoftPenaltyReportDTO evaluate(List<ExamSession> sessions, Map<String, Integer> weights) {
        List<Invigilator> roster = sessions == null ? List.of() : sessions.stream()
                .filter(Objects::nonNull).filter(s -> s.getInvigilators() != null)
                .flatMap(s -> s.getInvigilators().stream()).toList();
        return evaluate(sessions, weights, roster);
    }

    public SoftPenaltyReportDTO evaluate(List<ExamSession> sessions, Map<String, Integer> weights,
                                         List<Invigilator> roster) {
        return evaluate(sessions, weights, roster, ExamScoringCalendar.from(null));
    }

    public SoftPenaltyReportDTO evaluate(List<ExamSession> sessions, Map<String, Integer> weights,
                                         List<Invigilator> roster, ExamScoringCalendar calendar) {
        return evaluateWithCases(sessions, weights, roster, calendar, null);
    }

    SoftPenaltyReportDTO evaluateWithCases(List<ExamSession> sessions, Map<String, Integer> weights,
            List<Invigilator> roster, ExamScoringCalendar calendar, SoftPenaltyCaseCollector cases) {
        Map<String, Double> breakdown = new LinkedHashMap<>();
        List<String> suboptimalCases = new ArrayList<>();

        if (sessions == null || sessions.isEmpty()) {
            breakdown.put("SC-01", 0.0);
            breakdown.put("SC-02", 0.0);
            breakdown.put("SC-03", 0.0);
            breakdown.put("SC-04", 0.0);
            breakdown.put("SC-05", 0.0);
            breakdown.put("SC-06", 0.0);
            return SoftPenaltyReportDTO.builder()
                    .totalPenalty(0.0)
                    .fitnessScore(100.0)
                    .breakdownByConstraint(breakdown)
                    .suboptimalCases(suboptimalCases)
                    .build();
        }

        int w1 = weightOf(weights, "SC-01");
        int w2 = weightOf(weights, "SC-02");
        int w3 = weightOf(weights, "SC-03");
        int w4 = weightOf(weights, "SC-04");
        int w5 = weightOf(weights, "SC-05");
        int w6 = weightOf(weights, "SC-06");

        List<String> notes1 = new ArrayList<>();
        List<String> notes2 = new ArrayList<>();
        List<String> notes3 = new ArrayList<>();
        List<String> notes4 = new ArrayList<>();
        List<String> notes5 = new ArrayList<>();
        double p1 = evaluateSc01StudentSpacing(sessions, calendar, w1, notes1, cases);
        double p2 = evaluateSc02InvigilatorFairness(sessions, roster, w2, notes2, cases);
        double p3 = evaluateSc03ExamSpan(sessions, w3, notes3, cases);
        double p4 = evaluateSc04GeneralSubjectClustering(sessions, calendar, w4, notes4, cases);
        double p5 = evaluateSc05RoomFillRatio(sessions, w5, notes5, cases);
        List<String> notes6 = new ArrayList<>();
        var dailySubjectLoad = DailySubjectLoad.from(sessions, readClassification(sessions));
        double p6 = evaluateSc06DailySubjectLoad(dailySubjectLoad, w6, notes6, cases);
        for (List<String> notes : List.of(notes1, notes2, notes3, notes4, notes5, notes6)) {
            suboptimalCases.addAll(notes);
        }

        breakdown.put("SC-01", round2(p1));
        breakdown.put("SC-02", round2(p2));
        breakdown.put("SC-03", round2(p3));
        breakdown.put("SC-04", round2(p4));
        breakdown.put("SC-05", round2(p5));
        breakdown.put("SC-06", round2(p6));

        // Preserve the existing display scale; SC-06 adds only its separate penalty.
        double totalPenalty = round2(p1 + p2 + p3 + p4 + p5 + p6);
        double fitnessScore = round2(Math.max(0.0, 100.0 - Math.min(100.0, totalPenalty / 5.0)));

        return SoftPenaltyReportDTO.builder()
                .totalPenalty(totalPenalty)
                .fitnessScore(fitnessScore)
                .sc06UnknownRegistrations(dailySubjectLoad.unknownRegistrations())
                .sc06MissingClassRegistrations(dailySubjectLoad.missingClassRegistrations())
                .breakdownByConstraint(breakdown)
                .suboptimalCases(suboptimalCases)
                .build();
    }

    /**
     * SC-01: Khoảng cách 2 môn thi liên tiếp cùng SV >= 1 ca nghỉ hoặc >= 24h (hạn chế thi >= 2 môn/ngày).
     */
    private double evaluateSc01StudentSpacing(List<ExamSession> sessions, ExamScoringCalendar calendar,
                                               int weight, List<String> notes, SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        Map<String, List<ExamSession>> byStudent = new TreeMap<>();
        for (ExamSession s : sessions) {
            if (s.getExamDate() == null || s.getRegistrations() == null) continue;
            for (StudentRegistration reg : s.getRegistrations()) {
                if (reg.getMssv() != null) {
                    byStudent.computeIfAbsent(reg.getMssv(), k -> new ArrayList<>()).add(s);
                }
            }
        }
        int violations = 0;
        for (Map.Entry<String, List<ExamSession>> entry : byStudent.entrySet()) {
            List<ExamSession> list = entry.getValue();
            list.sort(Comparator.comparing(ExamSession::getExamDate).thenComparingInt(ExamSession::getTimeSlot));
            for (int i = 1; i < list.size(); i++) {
                ExamSession prev = list.get(i - 1);
                ExamSession curr = list.get(i);
                var rest = calendar.restBetween(prev, curr);
                if (!rest.sufficient()) {
                    violations++;
                    if (cases != null) cases.add("SC-01", rest.minutes() == null
                            ? "Không có ca nghỉ theo thứ tự ca."
                            : "Nghỉ " + Math.max(0, rest.minutes()) + " phút, thiếu ca nghỉ trọn vẹn.",
                            () -> List.of(prev, curr));
                    if (notes.size() < 20) {
                        notes.add("[SC-01] SV " + entry.getKey() + ": ca " + prev.getTimeSlot() + " ngày "
                                + prev.getExamDate() + " → ca " + curr.getTimeSlot() + " ngày " + curr.getExamDate()
                                + (rest.minutes() == null ? ", không có ca nghỉ theo thứ tự ca cũ."
                                    : ", nghỉ " + Math.max(0, rest.minutes()) + " phút và không có ca nghỉ trọn vẹn."));
                    }
                }
            }
        }
        return violations * (double) weight;
    }

    /**
     * SC-02: Cân đối số ca coi thi giữa các giảng viên (độ lệch chuẩn & tối đa <= 2 ca/ngày/GV).
     */
    private double evaluateSc02InvigilatorFairness(List<ExamSession> sessions, List<Invigilator> roster,
                                                  int weight, List<String> notes, SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        Map<Long, Integer> totalByInv = new HashMap<>();
        Map<Long, Invigilator> lecturers = new HashMap<>();
        for (Invigilator inv : roster) {
            if (inv != null && inv.isActive() && inv.getId() != null) {
                lecturers.put(inv.getId(), inv);
                totalByInv.put(inv.getId(), 0);
            }
        }
        Map<String, Integer> dailyByInv = new TreeMap<>();
        for (ExamSession s : sessions) {
            if (s.getExamDate() == null || s.getInvigilators() == null) continue;
            for (Invigilator inv : s.getInvigilators()) {
                if (inv.getId() == null) continue;
                lecturers.putIfAbsent(inv.getId(), inv);
                totalByInv.merge(inv.getId(), 1, Integer::sum);
                String dayKey = inv.getId() + "_" + s.getExamDate();
                dailyByInv.merge(dayKey, 1, Integer::sum);
            }
        }
        double penalty = 0.0;
        for (Map.Entry<String, Integer> e : dailyByInv.entrySet()) {
            if (e.getValue() > 2) {
                penalty += (e.getValue() - 2) * (double) weight;
                if (cases != null) cases.add("SC-02", "Có giảng viên coi " + e.getValue() + " ca trong ngày.",
                        () -> sessions.stream().filter(session -> session.getExamDate() != null
                                && session.getInvigilators() != null && session.getInvigilators().stream()
                                .anyMatch(inv -> e.getKey().equals(inv.getId() + "_" + session.getExamDate()))).toList());
                if (notes.size() < 20) {
                    notes.add("[SC-02] Giảng viên coi quá 2 ca trong ngày (" + e.getKey() + ": " + e.getValue() + " ca)");
                }
            }
        }
        Map<String, List<Integer>> groups = new TreeMap<>();
        totalByInv.forEach((id, count) -> {
            Invigilator inv = lecturers.get(id);
            String group = "Khoa " + Objects.toString(inv.getFacultyId(), "chưa gán")
                    + " / Bộ môn " + Objects.toString(inv.getDepartmentId(), "chưa gán");
            groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(count);
        });
        for (var group : groups.entrySet()) {
            List<Integer> counts = group.getValue();
            double mean = counts.stream().mapToInt(Integer::intValue).average().orElse(0.0);
            double variance = counts.stream()
                    .mapToDouble(v -> Math.pow(v - mean, 2))
                    .average().orElse(0.0);
            double stdDev = Math.sqrt(variance);
            penalty += stdDev * weight;
            if (cases != null && stdDev > 0) cases.add("SC-02", group.getKey() + ": lệch " + round2(stdDev) + " ca.",
                    () -> sessions.stream().filter(session -> session.getInvigilators() != null
                            && session.getInvigilators().stream().anyMatch(inv -> group.getKey().equals(
                            "Khoa " + Objects.toString(inv.getFacultyId(), "chưa gán")
                            + " / Bộ môn " + Objects.toString(inv.getDepartmentId(), "chưa gán")))).toList());
            if (stdDev > 0 && notes.size() < 20) {
                long unassigned = counts.stream().filter(count -> count == 0).count();
                notes.add("[SC-02] " + group.getKey() + ": độ lệch chuẩn " + round2(stdDev)
                        + " ca trên " + counts.size() + " giảng viên ("
                        + unassigned + " chưa được phân ca); số ca từ "
                        + Collections.min(counts) + " đến " + Collections.max(counts) + ".");
            }
        }
        return penalty;
    }

    /**
     * SC-03: Độ dài kỳ thi gọn gàng (phạt khi có ngày trống giữa ngày đầu và ngày cuối).
     */
    private double evaluateSc03ExamSpan(List<ExamSession> sessions, int weight, List<String> notes, SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        Set<LocalDate> activeDays = new TreeSet<>();
        for (ExamSession s : sessions) {
            if (s.getExamDate() != null) activeDays.add(s.getExamDate());
        }
        if (activeDays.size() <= 1) return 0.0;
        LocalDate minDate = ((TreeSet<LocalDate>) activeDays).first();
        LocalDate maxDate = ((TreeSet<LocalDate>) activeDays).last();
        long totalSpan = ChronoUnit.DAYS.between(minDate, maxDate) + 1;
        long gapDays = Math.max(0, totalSpan - activeDays.size());
        if (gapDays > 0 && notes.size() < 20) {
            notes.add("[SC-03] Kỳ thi có " + gapDays + " ngày trống giữa " + minDate + " và " + maxDate);
        }
        if (cases != null && gapDays > 0) {
            LocalDate previous = null;
            for (LocalDate next : activeDays) {
                LocalDate left = previous;
                if (left != null && ChronoUnit.DAYS.between(left, next) > 1) {
                    cases.add("SC-03", "Trống " + (ChronoUnit.DAYS.between(left, next) - 1) + " ngày giữa các ca.",
                            () -> sessions.stream().filter(s -> left.equals(s.getExamDate()) || next.equals(s.getExamDate())).toList());
                }
                previous = next;
            }
        }
        return gapDays * (double) weight;
    }

    /**
     * SC-04: Phân cụm môn Đại cương (nên ưu tiên đầu kỳ) và Chuyên ngành (cuối kỳ).
     */
    private double evaluateSc04GeneralSubjectClustering(List<ExamSession> sessions, ExamScoringCalendar calendar,
                                                        int weight, List<String> notes, SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        List<LocalDate> dates = sessions.stream().map(ExamSession::getExamDate)
                .filter(Objects::nonNull).sorted().toList();
        if (dates.isEmpty()) return 0.0;
        LocalDate fallbackStart = calendar.configuredStart() != null && !calendar.configuredStart().isAfter(dates.getFirst())
                ? calendar.configuredStart() : dates.getFirst();
        LocalDate examStart = sessions.stream().filter(s -> s.getExamSchedule() != null)
                .map(s -> s.getExamSchedule().getStartDate()).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(fallbackStart);
        Map<LocalDate, Integer> weeks = ExamScoringCalendar.eligibleWeeks(examStart, dates.getLast(), calendar.excludedDates());
        int misplaced = 0;
        for (ExamSession s : sessions) {
            if (s.getSubject() == null || s.getExamDate() == null) continue;
            var subject = s.getSubject();
            Integer actualWeek = weeks.get(s.getExamDate());
            Integer targetWeek = subject.getTargetWeek();
            boolean wrongWeek = actualWeek == null || (targetWeek != null ? !actualWeek.equals(targetWeek)
                    : subject.isGeneral() ? actualWeek != 1 : actualWeek == 1);
            if (wrongWeek) {
                misplaced++;
                if (cases != null) cases.add("SC-04", actualWeek == null ? "Ngày không thuộc tuần thi hợp lệ."
                        : "Môn thi ngoài tuần ưu tiên.", () -> List.of(s));
                if (notes.size() < 20) {
                    String target = targetWeek != null ? "tuần " + targetWeek
                            : subject.isGeneral() ? "tuần 1" : "tuần 2 trở đi";
                    notes.add("[SC-04] Môn " + subject.getSubjectCode() + " ngày " + s.getExamDate()
                            + (actualWeek == null ? " không thuộc ngày thi hợp lệ" : " ở tuần " + actualWeek)
                            + "; ưu tiên " + target + ".");
                }
            }
        }
        return misplaced * (double) weight * 0.5;
    }

    /**
     * SC-05: Tỷ lệ lấp đầy phòng thi đạt ngưỡng tối ưu 80% - 95%.
     */
    private double evaluateSc05RoomFillRatio(List<ExamSession> sessions, int weight, List<String> notes, SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        int suboptimalRooms = 0;
        for (ExamSession s : sessions) {
            if (s.getRoom() == null || s.getRoom().getCapacity() <= 0 || s.getRegistrations() == null) continue;
            int count = s.getRegistrations().size();
            if (count == 0) continue;
            double ratio = (double) count / s.getRoom().getCapacity();
            if (ratio < 0.80 || ratio > 0.95) {
                suboptimalRooms++;
                if (cases != null) cases.add("SC-05", String.format(java.util.Locale.ROOT,
                        "Phòng lấp đầy %.0f%% (ngoài 80%%–95%%).", ratio * 100.0), () -> List.of(s));
                if (notes.size() < 20) {
                    notes.add(String.format("[SC-05] Phòng %s lấp đầy %.0f%% (ngoài chuẩn 80%%-95%%)",
                            s.getRoom().getRoomCode(), ratio * 100.0));
                }
            }
        }
        return suboptimalRooms * (double) weight * 0.5;
    }

    private double evaluateSc06DailySubjectLoad(DailySubjectLoad load, int weight, List<String> notes,
                                                SoftPenaltyCaseCollector cases) {
        if (weight <= 0) return 0.0;
        long units = 0;
        for (var excess : load.excesses()) {
            units += excess.subjectCount() - 1;
            String message = (excess.administrativeClass() ? "Lớp hành chính" : "Sinh viên")
                    + " thi " + excess.subjectCount() + " môn trong ngày " + excess.date() + ".";
            // One reported case is one affected student/day or class/day; the penalty counts excess subjects.
            if (cases != null) cases.add("SC-06", message, excess::sessions);
            if (notes.size() < 20) notes.add("[SC-06] " + message);
        }
        return units * (double) weight;
    }

    private int weightOf(Map<String, Integer> weights, String code) {
        int defaultWeight = ConstraintConfigService.defaultSoftWeights().get(code);
        return weights == null ? defaultWeight : weights.getOrDefault(code, defaultWeight);
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}

