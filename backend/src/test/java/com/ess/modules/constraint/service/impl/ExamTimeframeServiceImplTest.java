package com.ess.modules.constraint.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.dto.TimeframeCapacityResponseDTO;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamTimeframeServiceImplTest {

    @Mock
    private ExamTimeframeConfigRepository timeframeRepository;

    @InjectMocks
    private ExamTimeframeServiceImpl timeframeService;

    private List<ExamSlotConfigDTO> validSlots() {
        return List.of(
                new ExamSlotConfigDTO(1, "Ca 1 (Sáng)", LocalTime.of(7, 30), 90, 20, true),
                new ExamSlotConfigDTO(2, "Ca 2 (Sáng)", LocalTime.of(9, 30), 90, 20, true),
                new ExamSlotConfigDTO(3, "Ca 3 (Chiều)", LocalTime.of(13, 30), 90, 20, true),
                new ExamSlotConfigDTO(4, "Ca 4 (Chiều)", LocalTime.of(15, 30), 90, 20, false)
        );
    }

    @Test
    void saveTimeframe_calculatesAvailableSlotsAndShortageWarning() {
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(List.of(LocalDate.of(2026, 6, 12)))
                .slots(validSlots())
                .requiredSlots(15)
                .build();

        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        when(timeframeRepository.save(any(ExamTimeframeConfig.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        assertThat(response.getValidDays()).isEqualTo(3);
        assertThat(response.getActiveSlotsPerDay()).isEqualTo(3);
        assertThat(response.getTotalAvailableSlots()).isEqualTo(9);
        assertThat(response.isShortage()).isTrue();
        assertThat(response.getWarningMessage()).contains("15 ca");
    }

    @Test
    void saveTimeframe_throwsException_whenSlotsOverlapWithBuffer() {
        List<ExamSlotConfigDTO> overlappingSlots = List.of(
                new ExamSlotConfigDTO(1, "Ca 1", LocalTime.of(7, 30), 90, 20, true),
                new ExamSlotConfigDTO(2, "Ca 2", LocalTime.of(9, 10), 90, 20, true),
                new ExamSlotConfigDTO(3, "Ca 3", LocalTime.of(13, 30), 90, 20, true),
                new ExamSlotConfigDTO(4, "Ca 4", LocalTime.of(15, 30), 90, 20, true)
        );
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .slots(overlappingSlots)
                .requiredSlots(10)
                .build();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("chồng lấn");
    }

    @Test
    void saveTimeframe_updatesExistingSlotsWithoutReplacingTheirDatabaseIds() {
        ExamTimeframeConfig existing = existingTimeframe();
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(existing));
        when(timeframeRepository.save(any(ExamTimeframeConfig.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(validRequest(validSlots(), null));

        assertThat(response.getConfig().getSlots())
                .extracting(ExamSlotConfigDTO::getSlotNumber)
                .containsExactly(1, 2, 3, 4);
        assertThat(existing.getSlots())
                .extracting(ExamSlotConfig::getId)
                .containsExactly(1L, 2L, 3L, 4L);
    }

    @Test
    void saveTimeframe_rejectsWhenAllSlotsAreDisabled() {
        List<ExamSlotConfigDTO> disabledSlots = validSlots().stream()
                .peek(slot -> slot.setEnabled(false))
                .toList();
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(disabledSlots, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ít nhất một ca");
    }

    @Test
    void saveTimeframe_rejectsSlotThatRunsPastMidnight() {
        List<ExamSlotConfigDTO> slots = new ArrayList<>(validSlots());
        slots.get(0).setStartTime(LocalTime.of(23, 0));
        slots.get(1).setStartTime(LocalTime.of(1, 0));
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(slots, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("24:00");
    }

    @Test
    void saveTimeframe_rejectsNullExcludedDate() {
        List<LocalDate> excludedDates = Arrays.asList((LocalDate) null);
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(validSlots(), excludedDates)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ngày nghỉ");
    }

    @Test
    void saveTimeframe_rejectsExcludedDateOutsideTimeframe() {
        List<LocalDate> excludedDates = List.of(LocalDate.of(2026, 6, 15));
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(validSlots(), excludedDates)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("nằm ngoài");
    }

    @Test
    void saveTimeframe_rejectsEndDateBeforeStartDate() {
        stubNewSave();
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 14))
                .endDate(LocalDate.of(2026, 6, 10))
                .excludedDates(List.of())
                .slots(validSlots())
                .requiredSlots(1)
                .build();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Ngày kết thúc");
    }

    @Test
    void saveTimeframe_rejectsSlotCountOtherThanFour() {
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(
                validRequest(validSlots().subList(0, 3), null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("đủ 4 ca");
    }

    @Test
    void saveTimeframe_rejectsDuplicateSlotNumbers() {
        List<ExamSlotConfigDTO> slots = new ArrayList<>(validSlots());
        slots.get(3).setSlotNumber(3);
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(slots, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("bị trùng");
    }

    @Test
    void saveTimeframe_rejectsUnsupportedDuration() {
        List<ExamSlotConfigDTO> slots = new ArrayList<>(validSlots());
        slots.get(0).setDurationMinutes(75);
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(slots, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("60, 90 hoặc 120");
    }

    @Test
    void saveTimeframe_rejectsBufferOutsideAllowedRange() {
        List<ExamSlotConfigDTO> slots = new ArrayList<>(validSlots());
        slots.get(0).setBufferMinutes(14);
        stubNewSave();

        assertThatThrownBy(() -> timeframeService.saveTimeframe(validRequest(slots, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("15 đến 30");
    }

    @Test
    void saveTimeframe_acceptsNullOrEmptyExcludedDates() {
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        when(timeframeRepository.save(any(ExamTimeframeConfig.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(timeframeService.saveTimeframe(validRequest(validSlots(), null)).getValidDays()).isEqualTo(4);
        assertThat(timeframeService.saveTimeframe(validRequest(validSlots(), List.of())).getValidDays()).isEqualTo(4);
    }

    @Test
    void saveTimeframe_calculatesLargeDateRangeWithoutLosingDays() {
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(1900, 1, 1))
                .endDate(LocalDate.of(9999, 12, 31))
                .excludedDates(List.of(LocalDate.of(2026, 6, 12)))
                .slots(validSlots())
                .requiredSlots(1)
                .build();
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        when(timeframeRepository.save(any(ExamTimeframeConfig.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        assertThat(response.getValidDays()).isEqualTo(2_535_826L);
        assertThat(response.getTotalAvailableSlots()).isEqualTo(7_607_478L);
    }

    @Test
    void saveTimeframe_excludesSundaysFromValidDays() {
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(List.of(LocalDate.of(2026, 6, 12)))
                .slots(validSlots())
                .requiredSlots(10)
                .build();
        stubNewSave();

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        // 10/06 (T4), 11/06 (T5), 13/06 (T7) => 3 ngày x 3 ca = 9 ca; Chủ nhật 14/06 và ngày nghỉ 12/06 bị loại.
        assertThat(response.getValidDays()).isEqualTo(3);
        assertThat(response.getTotalAvailableSlots()).isEqualTo(9);
        assertThat(response.isShortage()).isTrue();
        assertThat(response.getWarningMessage()).contains("10 ca").contains("9 ca");
    }

    @Test
    void saveTimeframe_countsOnlySundaysPeriodAsZeroValidDays() {
        // 13/06/2026 là thứ Bảy, 14/06/2026 là Chủ nhật; kỳ chỉ gồm Chủ nhật.
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 14))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(List.of())
                .slots(validSlots())
                .requiredSlots(1)
                .build();
        stubNewSave();

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        assertThat(response.getValidDays()).isZero();
        assertThat(response.getTotalAvailableSlots()).isZero();
        assertThat(response.isShortage()).isTrue();
    }

    @Test
    void saveTimeframe_doesNotDoubleSubtractHolidayFallingOnSunday() {
        // Ngày nghỉ 14/06/2026 trùng Chủ nhật: chỉ bị loại một lần.
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 13))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(List.of(LocalDate.of(2026, 6, 14)))
                .slots(validSlots())
                .requiredSlots(3)
                .build();
        stubNewSave();

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        assertThat(response.getValidDays()).isEqualTo(1);
        assertThat(response.getTotalAvailableSlots()).isEqualTo(3);
        assertThat(response.isShortage()).isFalse();
    }

    @Test
    void saveTimeframe_countsCompleteAndPartialWeeksAcrossYearBoundary() {
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2023, 12, 31))
                .endDate(LocalDate.of(2024, 1, 8))
                .excludedDates(List.of(LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 7)))
                .slots(validSlots())
                .requiredSlots(18)
                .build();
        stubNewSave();

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        // 9 inclusive days minus 2 Sundays and 1 additional holiday.
        assertThat(response.getValidDays()).isEqualTo(6L);
        assertThat(response.getTotalAvailableSlots()).isEqualTo(18L);
        assertThat(response.isShortage()).isFalse();
        assertThat(response.getWarningMessage()).isNull();
    }

    @Test
    void saveTimeframe_noShortageWhenRequiredSlotsEqualAvailableSlots() {
        ExamTimeframeConfigDTO request = ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(List.of(LocalDate.of(2026, 6, 12)))
                .slots(validSlots())
                .requiredSlots(9)
                .build();
        stubNewSave();

        TimeframeCapacityResponseDTO response = timeframeService.saveTimeframe(request);

        assertThat(response.getTotalAvailableSlots()).isEqualTo(9);
        assertThat(response.isShortage()).isFalse();
        assertThat(response.getWarningMessage()).isNull();
    }

    @Test
    void getCurrentTimeframe_returnsNullWhenNoConfigurationExists() {
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());

        assertThat(timeframeService.getCurrentTimeframe()).isNull();
    }

    @Test
    void getCurrentTimeframe_returnsCapacityWhenConfigurationExists() {
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(existingTimeframe()));

        TimeframeCapacityResponseDTO response = timeframeService.getCurrentTimeframe();

        assertThat(response.getValidDays()).isEqualTo(4);
        assertThat(response.isShortage()).isFalse();
        assertThat(response.getWarningMessage()).isNull();
    }

    private ExamTimeframeConfigDTO validRequest(List<ExamSlotConfigDTO> slots, List<LocalDate> excludedDates) {
        return ExamTimeframeConfigDTO.builder()
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .excludedDates(excludedDates)
                .slots(slots)
                .requiredSlots(1)
                .build();
    }

    private ExamTimeframeConfig existingTimeframe() {
        ExamTimeframeConfig config = ExamTimeframeConfig.builder()
                .id(10L)
                .startDate(LocalDate.of(2026, 6, 10))
                .endDate(LocalDate.of(2026, 6, 14))
                .requiredSlots(1)
                .excludedDates(new HashSet<>())
                .slots(new ArrayList<>())
                .build();
        for (ExamSlotConfigDTO dto : validSlots()) {
            config.getSlots().add(ExamSlotConfig.builder()
                    .id((long) dto.getSlotNumber())
                    .timeframeConfig(config)
                    .slotNumber(dto.getSlotNumber())
                    .label(dto.getLabel())
                    .startTime(dto.getStartTime())
                    .durationMinutes(dto.getDurationMinutes())
                    .bufferMinutes(dto.getBufferMinutes())
                    .enabled(dto.isEnabled())
                    .build());
        }
        return config;
    }

    private void stubNewSave() {
        lenient().when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.empty());
        lenient().when(timeframeRepository.save(any(ExamTimeframeConfig.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }
}