package com.ess.modules.constraint.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.dto.TimeframeCapacityResponseDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ExamTimeframeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExamTimeframeServiceImpl implements ExamTimeframeService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    private static final Set<Integer> ALLOWED_DURATIONS = Set.of(60, 90, 120);

    private final ExamTimeframeConfigRepository timeframeRepository;

    @Override
    @Transactional(readOnly = true)
    public TimeframeCapacityResponseDTO getCurrentTimeframe() {
        return timeframeRepository.findTopByOrderByIdDesc()
                .map(this::buildCapacityResponse)
                .orElse(null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TimeframeCapacityResponseDTO saveTimeframe(ExamTimeframeConfigDTO request) {
        lockSchedulingPolicy();
        validateTimeframe(request);

        ExamTimeframeConfig entity = timeframeRepository.findTopByOrderByIdDesc()
                .orElseGet(ExamTimeframeConfig::new);

        entity.setStartDate(request.getStartDate());
        entity.setEndDate(request.getEndDate());
        entity.setRequiredSlots(request.getRequiredSlots());
        entity.getExcludedDates().clear();
        if (request.getExcludedDates() != null) {
            entity.getExcludedDates().addAll(request.getExcludedDates());
        }

        Map<Integer, ExamSlotConfig> existingSlots = new HashMap<>();
        entity.getSlots().forEach(slot -> existingSlots.put(slot.getSlotNumber(), slot));
        Set<Integer> requestedSlotNumbers = request.getSlots().stream()
                .map(ExamSlotConfigDTO::getSlotNumber)
                .collect(Collectors.toSet());
        entity.getSlots().removeIf(slot -> !requestedSlotNumbers.contains(slot.getSlotNumber()));

        for (ExamSlotConfigDTO slotDto : request.getSlots()) {
            ExamSlotConfig slot = existingSlots.get(slotDto.getSlotNumber());
            if (slot == null) {
                slot = ExamSlotConfig.builder()
                        .timeframeConfig(entity)
                        .slotNumber(slotDto.getSlotNumber())
                        .build();
                entity.getSlots().add(slot);
            }
            slot.setLabel(slotDto.getLabel().trim());
            slot.setStartTime(slotDto.getStartTime());
            slot.setDurationMinutes(slotDto.getDurationMinutes());
            slot.setBufferMinutes(slotDto.getBufferMinutes());
            slot.setEnabled(slotDto.isEnabled());
        }

        return buildCapacityResponse(timeframeRepository.save(entity));
    }

    private void validateTimeframe(ExamTimeframeConfigDTO request) {
        if (request == null || request.getStartDate() == null || request.getEndDate() == null) {
            throw new BusinessException(400, "Ngày bắt đầu và kết thúc kỳ thi không được để trống");
        }
        if (request.getEndDate().isBefore(request.getStartDate())) {
            throw new BusinessException(400, "Ngày kết thúc kỳ thi phải lớn hơn hoặc bằng ngày bắt đầu");
        }
        if (request.getRequiredSlots() < 1) {
            throw new BusinessException(400, "Số ca thi cần tổ chức phải lớn hơn hoặc bằng 1");
        }
        if (request.getSlots() == null || request.getSlots().size() != 4) {
            throw new BusinessException(400, "Phải cấu hình đủ 4 ca thi chuẩn (2 ca sáng, 2 ca chiều)");
        }

        if (request.getExcludedDates() != null) {
            for (LocalDate excludedDate : request.getExcludedDates()) {
                if (excludedDate == null) {
                    throw new BusinessException(400, "Danh sách ngày nghỉ không được chứa giá trị null");
                }
                if (excludedDate.isBefore(request.getStartDate())
                        || excludedDate.isAfter(request.getEndDate())) {
                    throw new BusinessException(400, "Ngày nghỉ nằm ngoài khoảng thời gian kỳ thi");
                }
            }
        }

        Set<Integer> slotNumbers = new HashSet<>();
        for (ExamSlotConfigDTO slot : request.getSlots()) {
            if (slot == null) {
                throw new BusinessException(400, "Cấu hình ca thi không được để trống");
            }
            if (slot.getSlotNumber() < 1 || slot.getSlotNumber() > 4) {
                throw new BusinessException(400, "Số thứ tự ca phải từ 1 đến 4");
            }
            if (!slotNumbers.add(slot.getSlotNumber())) {
                throw new BusinessException(400, "Số thứ tự ca thi bị trùng: Ca " + slot.getSlotNumber());
            }
            if (slot.getLabel() == null || slot.getLabel().isBlank()) {
                throw new BusinessException(400, "Tên ca thi không được để trống");
            }
            if (slot.getStartTime() == null) {
                throw new BusinessException(400, "Giờ bắt đầu ca thi không được để trống");
            }
            if (!ALLOWED_DURATIONS.contains(slot.getDurationMinutes())) {
                throw new BusinessException(400, "Thời lượng ca thi chỉ hỗ trợ 60, 90 hoặc 120 phút");
            }
            if (slot.getBufferMinutes() < 15 || slot.getBufferMinutes() > 30) {
                throw new BusinessException(400, "Khoảng nghỉ dọn phòng phải từ 15 đến 30 phút");
            }
            int startMinute = toMinutes(slot.getStartTime());
            int endMinute = startMinute + slot.getDurationMinutes();
            if (endMinute > 24 * 60) {
                throw new BusinessException(400, String.format(
                        "Ca %d kết thúc sau 24:00", slot.getSlotNumber()));
            }
            if ((slot.getSlotNumber() <= 2 && startMinute >= 12 * 60)
                    || (slot.getSlotNumber() >= 3 && startMinute < 12 * 60)) {
                throw new BusinessException(400, String.format(
                        "Giờ bắt đầu không đúng buổi của Ca %d", slot.getSlotNumber()));
            }
        }

        List<ExamSlotConfigDTO> activeSlots = request.getSlots().stream()
                .filter(ExamSlotConfigDTO::isEnabled)
                .sorted(Comparator.comparingInt(ExamSlotConfigDTO::getSlotNumber))
                .toList();
        if (activeSlots.isEmpty()) {
            throw new BusinessException(400, "Phải bật ít nhất một ca thi");
        }

        for (int i = 0; i < activeSlots.size() - 1; i++) {
            ExamSlotConfigDTO current = activeSlots.get(i);
            ExamSlotConfigDTO next = activeSlots.get(i + 1);
            int earliestNextStart = toMinutes(current.getStartTime())
                    + current.getDurationMinutes() + current.getBufferMinutes();
            if (earliestNextStart > toMinutes(next.getStartTime())) {
                throw new BusinessException(400, String.format(
                        "Ca %d kết thúc + thời gian dọn phòng bị chồng lấn với giờ bắt đầu Ca %d",
                        current.getSlotNumber(), next.getSlotNumber()));
            }
        }
    }

    private int toMinutes(LocalTime time) {
        return time.getHour() * 60 + time.getMinute();
    }

    private TimeframeCapacityResponseDTO buildCapacityResponse(ExamTimeframeConfig entity) {
        long validDays = countValidDays(entity.getStartDate(), entity.getEndDate(), entity.getExcludedDates());
        long activeSlotsPerDay = entity.getSlots().stream().filter(ExamSlotConfig::isEnabled).count();
        long totalAvailableSlots = validDays * activeSlotsPerDay;
        boolean shortage = totalAvailableSlots < entity.getRequiredSlots();

        String warning = shortage
                ? String.format("Cảnh báo: Không đủ sức chứa! Cần tối thiểu %d ca nhưng hiện chỉ có %d ca khả dụng.",
                        entity.getRequiredSlots(), totalAvailableSlots)
                : null;

        ExamTimeframeConfigDTO dto = ExamTimeframeConfigDTO.builder()
                .startDate(entity.getStartDate())
                .endDate(entity.getEndDate())
                .excludedDates(entity.getExcludedDates().stream().sorted().toList())
                .requiredSlots(entity.getRequiredSlots())
                .slots(entity.getSlots().stream()
                        .map(s -> ExamSlotConfigDTO.builder()
                                .slotNumber(s.getSlotNumber())
                                .label(s.getLabel())
                                .startTime(s.getStartTime())
                                .durationMinutes(s.getDurationMinutes())
                                .bufferMinutes(s.getBufferMinutes())
                                .enabled(s.isEnabled())
                                .build())
                        .toList())
                .build();

        return TimeframeCapacityResponseDTO.builder()
                .config(dto)
                .validDays(validDays)
                .activeSlotsPerDay(activeSlotsPerDay)
                .totalAvailableSlots(totalAvailableSlots)
                .shortage(shortage)
                .warningMessage(warning)
                .build();
    }

    private long countValidDays(LocalDate startDate, LocalDate endDate, Set<LocalDate> excludedDates) {
        if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
            return 0L;
        }
        // Mỗi ngày chỉ được tính một lần: loại Chủ nhật và ngày nghỉ/sự kiện,
        // không trừ hai lần khi ngày nghỉ trùng Chủ nhật (ESS-36 / ESS-158, ESS-159).
        long days = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        int daysUntilSunday = DayOfWeek.SUNDAY.getValue() - startDate.getDayOfWeek().getValue();
        // Each complete week has one Sunday. The final partial week can have at most one.
        long sundays = days / 7 + (daysUntilSunday < days % 7 ? 1 : 0);
        long excludedNonSundays = excludedDates == null ? 0L : excludedDates.stream()
                .filter(day -> day != null && !day.isBefore(startDate) && !day.isAfter(endDate)
                        && day.getDayOfWeek() != DayOfWeek.SUNDAY)
                .count();
        return days - sundays - excludedNonSundays;
    }
}