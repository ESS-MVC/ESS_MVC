package com.ess.modules.constraint.service;

import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.schedule.entity.ExamSession;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Exam calendar shared by soft scoring and the cluster's six-day examination weeks. */
public final class ExamScoringCalendar {
    private static final int DAYS_PER_EXAM_WEEK = 6;
    private static final int LEGACY_SLOTS_PER_DAY = 4;
    private static final Duration FULL_DAY = Duration.ofHours(24);

    private final LocalDate from;
    private final LocalDate to;
    private final Set<LocalDate> excluded;
    private final List<Slot> enabledSlots;

    private record Slot(int number, LocalTime start, int minutes) {}
    public record StudentRest(boolean sufficient, Long minutes) {}

    private ExamScoringCalendar(LocalDate from, LocalDate to, Set<LocalDate> excluded, List<Slot> enabledSlots) {
        this.from = from;
        this.to = to;
        this.excluded = excluded;
        this.enabledSlots = enabledSlots;
    }

    public static ExamScoringCalendar from(ExamTimeframeConfig timeframe) {
        if (timeframe == null) return new ExamScoringCalendar(null, null, Set.of(), List.of());
        Set<LocalDate> holidays = timeframe.getExcludedDates() == null
                ? Set.of() : Set.copyOf(timeframe.getExcludedDates());
        var slots = timeframe.getSlots() == null ? List.<Slot>of() : timeframe.getSlots().stream()
                .filter(slot -> slot.isEnabled() && slot.getStartTime() != null && slot.getDurationMinutes() > 0)
                .map(slot -> new Slot(slot.getSlotNumber(), slot.getStartTime(), slot.getDurationMinutes())).toList();
        return new ExamScoringCalendar(timeframe.getStartDate(), timeframe.getEndDate(), holidays, slots);
    }

    public LocalDate configuredStart() {
        return from;
    }

    public Set<LocalDate> excludedDates() {
        return excluded;
    }

    public StudentRest restBetween(ExamSession previous, ExamSession next) {
        var previousSlot = findSlot(previous);
        var nextSlot = findSlot(next);
        if (previousSlot == null || nextSlot == null) {
            // Older schedules lack a verifiable clock. Keep the legacy ordinal behavior.
            long days = ChronoUnit.DAYS.between(previous.getExamDate(), next.getExamDate());
            long slots = days * LEGACY_SLOTS_PER_DAY + next.getTimeSlot() - previous.getTimeSlot();
            return new StudentRest(slots >= 2, null);
        }

        // Provisional literal rest: previous exam end to next exam start, OR one full enabled intervening slot.
        int previousMinutes = previous.getDurationMinutes() > 0 ? previous.getDurationMinutes() : previousSlot.minutes();
        LocalDateTime end = previous.getExamDate().atTime(previousSlot.start()).plusMinutes(previousMinutes);
        LocalDateTime start = next.getExamDate().atTime(nextSlot.start());
        Duration elapsed = Duration.between(end, start);
        if (elapsed.compareTo(FULL_DAY) >= 0) return new StudentRest(true, elapsed.toMinutes());

        for (LocalDate date = end.toLocalDate(); !date.isAfter(start.toLocalDate()); date = date.plusDays(1)) {
            if (!isConfiguredDay(date)) continue;
            for (Slot slot : enabledSlots) {
                LocalDateTime slotStart = date.atTime(slot.start());
                if (!slotStart.isBefore(end) && !slotStart.plusMinutes(slot.minutes()).isAfter(start)) {
                    return new StudentRest(true, elapsed.toMinutes());
                }
            }
        }
        return new StudentRest(false, elapsed.toMinutes());
    }

    boolean hasConfiguredDateRange() {
        return from != null && to != null && !from.isAfter(to);
    }

    boolean hasConfiguredClockFor(ExamSession session) {
        return findSlot(session) != null;
    }

    private Slot findSlot(ExamSession session) {
        if (!isConfiguredDay(session.getExamDate())) return null;
        return enabledSlots.stream().filter(slot -> slot.number() == session.getTimeSlot()).findFirst().orElse(null);
    }

    private boolean isConfiguredDay(LocalDate date) {
        return from != null && to != null && date != null && !date.isBefore(from) && !date.isAfter(to)
                && !excluded.contains(date);
    }

    /** Week 1 contains the first six eligible dates; Sundays and configured holidays never advance the count. */
    public static Map<LocalDate, Integer> eligibleWeeks(LocalDate start, LocalDate end, Set<LocalDate> holidays) {
        Map<LocalDate, Integer> weeks = new LinkedHashMap<>();
        if (start == null || end == null || start.isAfter(end)) return weeks;

        Set<LocalDate> exclusions = holidays == null ? Set.of() : holidays;
        int eligibleDays = 0;
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (date.getDayOfWeek() == DayOfWeek.SUNDAY || exclusions.contains(date)) continue;
            weeks.put(date, eligibleDays / DAYS_PER_EXAM_WEEK + 1);
            eligibleDays++;
        }
        return weeks;
    }
}
