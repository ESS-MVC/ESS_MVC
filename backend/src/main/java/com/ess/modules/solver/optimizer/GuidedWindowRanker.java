package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.ExamScoringCalendar;
import com.ess.modules.constraint.service.DailySubjectLoad;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;

import java.time.LocalDate;
import java.util.*;

/** Soft ordering only; never drops a window or changes the exact five-criterion scorer. */
final class GuidedWindowRanker {
    private GuidedWindowRanker() {}
    private static final Comparator<ExamSession> CHRONOLOGICAL = Comparator
            .comparing(ExamSession::getExamDate).thenComparingInt(ExamSession::getTimeSlot);

    private record ScoredWindow(SectionCandidatePlanner.Window window, double estimate) {}
    private record Neighbors(ExamSession before, ExamSession after) {}

    static List<SectionCandidatePlanner.Window> order(List<SectionCandidatePlanner.Window> windows,
            Subject subject, Set<String> studentCodes, List<ExamSession> generated,
            ExamScoringCalendar calendar, Map<LocalDate, Integer> weeks,
            int spacingWeight, int clusterWeight, Runnable budget) {
        return order(windows, subject, studentCodes, generated, calendar, weeks, spacingWeight, clusterWeight,
                null, Set.of(), Set.of(), 0, budget);
    }

    static List<SectionCandidatePlanner.Window> order(List<SectionCandidatePlanner.Window> windows,
            Subject subject, Set<String> studentCodes, List<ExamSession> generated,
            ExamScoringCalendar calendar, Map<LocalDate, Integer> weeks,
            int spacingWeight, int clusterWeight, DailySubjectLoad dailyLoad, Set<String> regularStudents,
            Set<DailySubjectLoad.AdministrativeClass> regularClasses, int dailyWeight, Runnable budget) {
        if (spacingWeight <= 0 && clusterWeight <= 0 && dailyWeight <= 0) return List.copyOf(windows);
        var history = new HashMap<String, List<ExamSession>>();
        if (spacingWeight > 0) {
            for (var existing : generated) {
                budget.run();
                for (var registration : existing.getRegistrations()) {
                    String code = SectionDemandCompiler.norm(registration.getMssv());
                    if (studentCodes.contains(code)) history.computeIfAbsent(code, ignored -> new ArrayList<>()).add(existing);
                }
            }
            history.values().forEach(list -> list.sort(CHRONOLOGICAL));
        }

        var ranked = new ArrayList<ScoredWindow>(windows.size());
        for (var window : windows) {
            budget.run();
            double estimate = misplaced(subject, weeks.get(window.date())) ? Math.max(0, clusterWeight) * 0.5 : 0;
            if (dailyWeight > 0 && dailyLoad != null) {
                estimate += (double) dailyWeight * dailyLoad.addedExcess(window.date(), subject, regularStudents, regularClasses);
            }
            if (spacingWeight > 0 && !history.isEmpty()) {
                var trial = ExamSession.builder().examDate(window.date()).timeSlot(window.slot())
                        .durationMinutes(subject.getDefaultDuration()).build();
                // Different students often share the same two neighboring exam sessions.
                // Cache each pair's delta for this trial; the exact score is calculated only on complete graphs.
                Map<Neighbors, Integer> deltas = new HashMap<>();
                long accumulated = 0;
                int scanned = 0;
                for (var previousExams : history.values()) {
                    if ((scanned++ & 63) == 0) budget.run();
                    int position = Collections.binarySearch(previousExams, trial, CHRONOLOGICAL);
                    if (position < 0) position = -position - 1;
                    var before = position == 0 ? null : previousExams.get(position - 1);
                    var after = position == previousExams.size() ? null : previousExams.get(position);
                    accumulated += deltas.computeIfAbsent(new Neighbors(before, after), pair ->
                            violation(pair.before(), trial, calendar) + violation(trial, pair.after(), calendar)
                                    - violation(pair.before(), pair.after(), calendar));
                }
                estimate += (double) spacingWeight * accumulated;
            }
            ranked.add(new ScoredWindow(window, estimate));
        }
        // TimSort is stable: original order is retained on ties, and all windows remain searchable.
        ranked.sort(Comparator.comparingDouble(ScoredWindow::estimate));
        return ranked.stream().map(ScoredWindow::window).toList();
    }

    private static boolean misplaced(Subject subject, Integer week) {
        if (week == null) return true;
        Integer target = subject.getTargetWeek();
        return target != null ? !Objects.equals(week, target) : subject.isGeneral() ? week != 1 : week == 1;
    }

    private static int violation(ExamSession earlier, ExamSession later, ExamScoringCalendar calendar) {
        return earlier != null && later != null && !calendar.restBetween(earlier, later).sufficient() ? 1 : 0;
    }
}
