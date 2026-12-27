package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.dto.CurrentSoftPenaltyReportDTO;
import com.ess.modules.constraint.dto.CurrentSoftPenaltyReportDTO.*;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CurrentSoftPenaltyReportService {
    private static final List<String> CODES = List.of("SC-01", "SC-02", "SC-03", "SC-04", "SC-05", "SC-06");
    private final ExamScheduleRepository schedules;
    private final ExamSessionRepository sessions;
    private final ConstraintConfigService configs;
    private final ExamTimeframeConfigRepository timeframes;
    private final InvigilatorRepository invigilators;
    private final SoftConstraintEvaluator evaluator;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CurrentSoftPenaltyReportDTO report(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 3 || ids.stream().anyMatch(id -> id == null || id <= 0)
                || new LinkedHashSet<>(ids).size() != ids.size()) {
            throw new BusinessException("Vui lòng chọn từ 1 đến 3 mã lịch thi khác nhau.");
        }
        var saved = ids.stream().map(id -> schedules.findById(id).orElseThrow(
                () -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + id))).toList();
        var weights = Map.copyOf(configs.getSoftWeightsMap());
        var roster = invigilators.findAll().stream().filter(Invigilator::isActive).toList();
        var calendar = ExamScoringCalendar.from(timeframes.findTopByOrderByIdDesc().orElse(null));
        var result = saved.stream().map(schedule -> {
            var scheduled = sessions.findByExamScheduleId(schedule.getId());
            // Same calendar used by legacy compare; the evaluator falls back only for a pair
            // with an unverifiable clock instead of discarding valid slots for the entire schedule.
            var cases = new SoftPenaltyCaseCollector();
            var score = evaluator.evaluateWithCases(scheduled, weights, roster, calendar, cases);
            String calendarBasis = scheduled.isEmpty() ? "NO_SESSIONS"
                    : !calendar.hasConfiguredDateRange() ? "ORDINAL_FALLBACK"
                    : scheduled.stream().allMatch(calendar::hasConfiguredClockFor) ? "CURRENT_DATE_RANGE"
                    : "CURRENT_WITH_ORDINAL_FALLBACK";
            Map<Long, SessionRef> refs = new HashMap<>();
            for (var session : scheduled) {
                refs.put(session.getId(), new SessionRef(session.getId(), session.getExamDate(), session.getTimeSlot(),
                        session.getSubject() == null ? null : session.getSubject().getSubjectCode(),
                        session.getRoom() == null ? null : session.getRoom().getRoomCode()));
            }
            var criteria = CODES.stream().map(code -> {
                var c = cases.summary(code);
                return new Criterion(code, weights.getOrDefault(code, ConstraintConfigService.defaultSoftWeights().get(code)),
                        BigDecimal.valueOf(score.getBreakdownByConstraint().get(code)), c.totalCases(),
                        c.examples().stream().map(e -> new Example(e.message(), e.affectedSessions(),
                                e.sessionIds().stream().map(refs::get).filter(Objects::nonNull).toList())).toList());
            }).toList();
            var total = BigDecimal.valueOf(score.getTotalPenalty());
            var shown = criteria.stream().map(Criterion::penalty).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new ScheduleScore(schedule.getId(), schedule.getAcademicTerm(), BigDecimal.valueOf(schedule.getFitnessScore()),
                    BigDecimal.valueOf(score.getFitnessScore()), total, total.subtract(shown),
                    calendarBasis, criteria, score.getSc06UnknownRegistrations(), score.getSc06MissingClassRegistrations());
        }).toList();
        return new CurrentSoftPenaltyReportDTO("CURRENT_CONFIG", Instant.now(), result);
    }
}
