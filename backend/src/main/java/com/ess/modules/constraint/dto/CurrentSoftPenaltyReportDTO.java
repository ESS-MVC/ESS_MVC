package com.ess.modules.constraint.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record CurrentSoftPenaltyReportDTO(String basis, Instant computedAt, List<ScheduleScore> reports) {
    public record ScheduleScore(long scheduleId, String academicTerm, BigDecimal savedFitnessScore,
                                BigDecimal currentFitnessScore, BigDecimal currentTotalPenalty,
                                BigDecimal displayRoundingAdjustment, String calendarBasis,
                                List<Criterion> criteria, int sc06UnknownRegistrations,
                                int sc06MissingClassRegistrations) {}
    public record Criterion(String code, int weight, BigDecimal penalty, int caseCount, List<Example> examples) {}
    public record Example(String detail, int affectedSessions, List<SessionRef> sessions) {}
    public record SessionRef(long id, LocalDate date, int slot, String subjectCode, String roomCode) {}
}
