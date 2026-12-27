package com.ess.modules.constraint.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Component
public class TimeframePolicy {

    public static final String TYPE_OUT_OF_RANGE = "TIMEFRAME_OUT_OF_RANGE";
    public static final String TYPE_EXCLUDED_DATE = "TIMEFRAME_EXCLUDED_DATE";
    public static final String TYPE_SLOT_DISABLED = "TIMEFRAME_SLOT_DISABLED";
    public static final String TYPE_BUFFER_INSUFFICIENT = "TIMEFRAME_BUFFER_INSUFFICIENT";

    public List<Conflict> validateSlot(LocalDate date, int slot, ExamTimeframeConfig config) {
        return validateSlot(date, slot, config, null);
    }

    public List<Conflict> validateSlot(LocalDate date, int slot, ExamTimeframeConfig config, Long sessionId) {
        return validateSlot(date, slot, config, sessionId, 0);
    }

    /** Uses the same timeframe checks and also enforces the exam's required duration. */
    public List<Conflict> validateSlot(LocalDate date, int slot, ExamTimeframeConfig config, Long sessionId,
            int examDurationMinutes) {
        List<Conflict> conflicts = new ArrayList<>();
        if (examDurationMinutes != 0 && !com.ess.common.util.ExamDurationPolicy.allowed(examDurationMinutes)) {
            conflicts.add(Conflict.builder().conflictType("HC09_INVALID_TIME_SLOT").sessionId1(sessionId)
                    .description("[HC-09] " + com.ess.common.util.ExamDurationPolicy.ERROR).isHardConstraint(true).build());
        }
        if (config == null || date == null) {
            return conflicts;
        }

        if ((config.getStartDate() != null && date.isBefore(config.getStartDate()))
                || (config.getEndDate() != null && date.isAfter(config.getEndDate()))) {
            conflicts.add(Conflict.builder()
                    .conflictType(TYPE_OUT_OF_RANGE)
                    .sessionId1(sessionId)
                    .description("[HC-09] Ngày " + date + " nằm ngoài khung thời gian thi đã cấu hình ("
                            + config.getStartDate() + " -> " + config.getEndDate() + ").")
                    .isHardConstraint(true)
                    .build());
        }

        if (config.getExcludedDates() != null && config.getExcludedDates().contains(date)) {
            conflicts.add(Conflict.builder()
                    .conflictType(TYPE_EXCLUDED_DATE)
                    .sessionId1(sessionId)
                    .description("[HC-09] Ngày " + date
                            + " là ngày nghỉ đã cấu hình trong khung giờ thi, không thể xếp ca.")
                    .isHardConstraint(true)
                    .build());
        }

        List<ExamSlotConfig> slots = config.getSlots();
        if (slots != null && !slots.isEmpty()) {
            ExamSlotConfig targetConfig = slots.stream()
                    .filter(s -> s != null && s.getSlotNumber() == slot)
                    .findFirst()
                    .orElse(null);
            if (targetConfig == null || !targetConfig.isEnabled()) {
                conflicts.add(Conflict.builder()
                        .conflictType(TYPE_SLOT_DISABLED)
                        .sessionId1(sessionId)
                        .description("[HC-09] Ca thi " + slot
                                + " hiện đang bị tắt hoặc không tồn tại trong cấu hình khung giờ.")
                        .isHardConstraint(true)
                        .build());
            } else {
                if ((examDurationMinutes > 0 && !com.ess.common.util.ExamDurationPolicy.allowed(targetConfig.getDurationMinutes()))
                        || (targetConfig.getDurationMinutes() > 0 && examDurationMinutes > targetConfig.getDurationMinutes())) {
                    conflicts.add(Conflict.builder().conflictType("HC09_INVALID_TIME_SLOT").sessionId1(sessionId)
                            .description("[HC-09] Ca thi " + slot + " chỉ có " + targetConfig.getDurationMinutes()
                                    + " phút, không đủ thời lượng " + examDurationMinutes + " phút của bài thi.")
                            .isHardConstraint(true).build());
                }
                validateSlotBuffer(targetConfig, slots, sessionId, conflicts);
            }
        }

        return conflicts;
    }

    public List<Conflict> validateDateRange(LocalDate startDate, LocalDate endDate, ExamTimeframeConfig config) {
        List<Conflict> conflicts = new ArrayList<>();
        if (config == null || startDate == null || endDate == null) {
            return conflicts;
        }
        if ((config.getStartDate() != null && startDate.isBefore(config.getStartDate()))
                || (config.getEndDate() != null && endDate.isAfter(config.getEndDate()))) {
            conflicts.add(Conflict.builder()
                    .conflictType(TYPE_OUT_OF_RANGE)
                    .description("[HC-09] Khoảng ngày yêu cầu (" + startDate + " -> " + endDate
                            + ") nằm ngoài khung thời gian thi đã cấu hình ("
                            + config.getStartDate() + " -> " + config.getEndDate() + ").")
                    .isHardConstraint(true)
                    .build());
        }
        if (config.getSlots() != null && !config.getSlots().isEmpty()) {
            boolean anyEnabled = config.getSlots().stream().anyMatch(s -> s != null && s.isEnabled());
            if (!anyEnabled) {
                conflicts.add(Conflict.builder()
                        .conflictType(TYPE_SLOT_DISABLED)
                        .description("[HC-09] Khung thời gian thi không có ca nào đang bật.")
                        .isHardConstraint(true)
                        .build());
            }
        }
        Set<LocalDate> excluded = config.getExcludedDates() != null ? config.getExcludedDates() : Set.of();
        boolean hasValidDay = false;
        for (LocalDate cur = startDate; !cur.isAfter(endDate); cur = cur.plusDays(1)) {
            if (!excluded.contains(cur)) {
                hasValidDay = true;
                break;
            }
        }
        if (!hasValidDay) {
            conflicts.add(Conflict.builder()
                    .conflictType(TYPE_EXCLUDED_DATE)
                    .description("[HC-09] Toàn bộ ngày trong khoảng yêu cầu đều là ngày nghỉ đã loại trừ.")
                    .isHardConstraint(true)
                    .build());
        }
        return conflicts;
    }

    public List<Conflict> validateSessions(List<ExamSession> sessions, ExamTimeframeConfig config) {
        List<Conflict> conflicts = new ArrayList<>();
        if (sessions == null || sessions.isEmpty() || config == null) {
            return conflicts;
        }
        for (ExamSession session : sessions) {
            if (session == null || session.getExamDate() == null) {
                continue;
            }
            conflicts.addAll(validateSlot(session.getExamDate(), session.getTimeSlot(), config, session.getId(), session.getDurationMinutes()));
        }
        return conflicts;
    }

    private void validateSlotBuffer(
            ExamSlotConfig targetConfig,
            List<ExamSlotConfig> allSlots,
            Long sessionId,
            List<Conflict> conflicts
    ) {
        if (targetConfig.getBufferMinutes() < 0 || targetConfig.getDurationMinutes() <= 0) {
            conflicts.add(Conflict.builder()
                    .conflictType(TYPE_BUFFER_INSUFFICIENT)
                    .sessionId1(sessionId)
                    .description("[HC-09] Ca thi " + targetConfig.getSlotNumber()
                            + " có thời lượng hoặc thời gian đệm không hợp lệ.")
                    .isHardConstraint(true)
                    .build());
            return;
        }
        if (targetConfig.getStartTime() == null) {
            return;
        }
        List<ExamSlotConfig> orderedEnabled = allSlots.stream()
                .filter(s -> s != null && s.isEnabled() && s.getStartTime() != null)
                .sorted(Comparator.comparingInt(ExamSlotConfig::getSlotNumber))
                .toList();
        for (int i = 0; i < orderedEnabled.size() - 1; i++) {
            ExamSlotConfig current = orderedEnabled.get(i);
            ExamSlotConfig next = orderedEnabled.get(i + 1);
            if (current.getSlotNumber() != targetConfig.getSlotNumber()
                    && next.getSlotNumber() != targetConfig.getSlotNumber()) {
                continue;
            }
            LocalTime earliestNextStart = current.getStartTime()
                    .plusMinutes(current.getDurationMinutes() + current.getBufferMinutes());
            if (earliestNextStart.isAfter(next.getStartTime())) {
                conflicts.add(Conflict.builder()
                        .conflictType(TYPE_BUFFER_INSUFFICIENT)
                        .sessionId1(sessionId)
                        .description("[HC-09] Thiếu thời gian đệm giữa ca " + current.getSlotNumber()
                                + " và ca " + next.getSlotNumber() + ".")
                        .isHardConstraint(true)
                        .build());
                return;
            }
        }
    }
}
