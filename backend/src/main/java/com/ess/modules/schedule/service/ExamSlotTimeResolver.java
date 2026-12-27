package com.ess.modules.schedule.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class ExamSlotTimeResolver {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");
    private static final int DEFAULT_DURATION_MINUTES = 90;

    private static volatile ExamScheduleSlotSnapshotRepository staticSnapshotRepository;

    public ExamSlotTimeResolver(ObjectProvider<ExamScheduleSlotSnapshotRepository> snapshotRepositoryProvider) {
        staticSnapshotRepository = snapshotRepositoryProvider != null
                ? snapshotRepositoryProvider.getIfAvailable()
                : null;
    }

    public static void setSnapshotRepository(ExamScheduleSlotSnapshotRepository snapshotRepository) {
        staticSnapshotRepository = snapshotRepository;
    }

    public static Map<Integer, ExamSlotConfig> resolveSlotConfigs(
            ExamTimeframeConfigRepository repository,
            ExamSchedule schedule
    ) {
        return resolveSlotConfigs(staticSnapshotRepository, repository, schedule);
    }

    public static Map<Integer, ExamSlotConfig> resolveSlotConfigs(
            ExamScheduleSlotSnapshotRepository snapshotRepository,
            ExamTimeframeConfigRepository repository,
            ExamSchedule schedule
    ) {
        // Editable drafts use the same live configuration as drag/drop validation.
        if (snapshotRepository != null && schedule != null && schedule.getId() != null
                && !"DRAFT".equalsIgnoreCase(schedule.getStatus())) {
            List<ExamScheduleSlotSnapshot> snapshots =
                    snapshotRepository.findByScheduleIdOrderBySlotNumberAsc(schedule.getId());
            if (snapshots != null && !snapshots.isEmpty()) {
                Map<Integer, ExamSlotConfig> fromSnapshot = new HashMap<>();
                for (ExamScheduleSlotSnapshot snap : snapshots) {
                    if (snap != null) {
                        fromSnapshot.put(snap.getSlotNumber(), ExamSlotConfig.builder()
                                .slotNumber(snap.getSlotNumber())
                                .label(snap.getLabel() != null ? snap.getLabel() : "Ca " + snap.getSlotNumber())
                                .startTime(snap.getStartTime())
                                .durationMinutes(snap.getDurationMinutes())
                                .bufferMinutes(snap.getBufferMinutes())
                                .enabled(snap.isEnabled())
                                .build());
                    }
                }
                return fromSnapshot;
            }
        }
        if (repository == null) {
            return Map.of();
        }
        ExamTimeframeConfig selected = selectApplicableTimeframe(repository, schedule);
        if (selected == null || selected.getSlots() == null || selected.getSlots().isEmpty()) {
            return Map.of();
        }
        Map<Integer, ExamSlotConfig> bySlot = new HashMap<>();
        for (ExamSlotConfig slot : selected.getSlots()) {
            if (slot != null) {
                bySlot.put(slot.getSlotNumber(), slot);
            }
        }
        return bySlot;
    }

    public static LocalTime resolveStartTime(int slot, Map<Integer, ExamSlotConfig> slotConfigs) {
        ExamSlotConfig config = slotConfigs != null ? slotConfigs.get(slot) : null;
        return (config != null && config.getStartTime() != null)
                ? config.getStartTime()
                : defaultStartTime(slot);
    }

    public static String formatTimeSlot(
            int slot,
            int sessionDurationMinutes,
            Map<Integer, ExamSlotConfig> slotConfigs
    ) {
        ExamSlotConfig config = slotConfigs != null ? slotConfigs.get(slot) : null;
        LocalTime startTime = resolveStartTime(slot, config);
        int effectiveDuration = resolveDuration(sessionDurationMinutes, config);

        if (startTime == null) {
            return sessionDurationMinutes > 0
                    ? "Ca " + slot + " (" + sessionDurationMinutes + " phút)"
                    : "Ca " + slot;
        }
        LocalTime endTime = startTime.plusMinutes(effectiveDuration);
        return "Ca " + slot + " (" + startTime.format(TIME_FORMATTER) + "-" + endTime.format(TIME_FORMATTER) + ")";
    }

    /**
     * Trả về khung giờ dạng "HH:mm – HH:mm" theo cấu hình ca thi và thời lượng thực tế của ca.
     */
    public static String formatTimeRange(
            int slot,
            int sessionDurationMinutes,
            Map<Integer, ExamSlotConfig> slotConfigs
    ) {
        LocalTime[] bounds = resolveTimeBounds(slot, sessionDurationMinutes, slotConfigs);
        if (bounds[0] == null || bounds[1] == null) {
            return "";
        }
        return bounds[0].format(TIME_FORMATTER) + " – " + bounds[1].format(TIME_FORMATTER);
    }

    /**
     * Trả về [giờ bắt đầu, giờ kết thúc] theo cấu hình ca thi và thời lượng thực tế của ca.
     * Phần tử có thể là {@code null} nếu không xác định được giờ bắt đầu.
     */
    public static LocalTime[] resolveTimeBounds(
            int slot,
            int sessionDurationMinutes,
            Map<Integer, ExamSlotConfig> slotConfigs
    ) {
        ExamSlotConfig config = slotConfigs != null ? slotConfigs.get(slot) : null;
        LocalTime startTime = resolveStartTime(slot, config);
        if (startTime == null) {
            return new LocalTime[]{null, null};
        }
        return new LocalTime[]{
                startTime,
                startTime.plusMinutes(resolveDuration(sessionDurationMinutes, config))
        };
    }

    private static LocalTime resolveStartTime(int slot, ExamSlotConfig config) {
        return (config != null && config.getStartTime() != null)
                ? config.getStartTime()
                : defaultStartTime(slot);
    }

    private static int resolveDuration(int sessionDurationMinutes, ExamSlotConfig config) {
        if (sessionDurationMinutes > 0) {
            return sessionDurationMinutes;
        }
        if (config != null && config.getDurationMinutes() > 0) {
            return config.getDurationMinutes();
        }
        return DEFAULT_DURATION_MINUTES;
    }

    private static ExamTimeframeConfig selectApplicableTimeframe(
            ExamTimeframeConfigRepository repository,
            ExamSchedule schedule
    ) {
        List<ExamTimeframeConfig> all = repository.findAll();
        if (all != null && !all.isEmpty()) {
            List<ExamTimeframeConfig> newestFirst = all.stream()
                    .sorted(Comparator.comparing(ExamTimeframeConfig::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();

            if (schedule != null && schedule.getStartDate() != null && schedule.getEndDate() != null) {
                LocalDate schedStart = schedule.getStartDate();
                LocalDate schedEnd = schedule.getEndDate();
                Optional<ExamTimeframeConfig> overlapping = newestFirst.stream()
                        .filter(cfg -> cfg.getStartDate() != null && cfg.getEndDate() != null
                                && !cfg.getEndDate().isBefore(schedStart)
                                && !cfg.getStartDate().isAfter(schedEnd))
                        .findFirst();
                if (overlapping.isPresent()) {
                    return overlapping.get();
                }
            }
            return newestFirst.get(0);
        }
        return repository.findTopByOrderByIdDesc().orElse(null);
    }

    private static LocalTime defaultStartTime(int slot) {
        return switch (slot) {
            case 1 -> LocalTime.of(7, 0);
            case 2 -> LocalTime.of(9, 30);
            case 3 -> LocalTime.of(13, 30);
            case 4 -> LocalTime.of(15, 30);
            default -> null;
        };
    }
}
