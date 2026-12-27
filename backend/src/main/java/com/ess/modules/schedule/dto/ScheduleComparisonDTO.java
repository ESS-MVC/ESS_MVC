package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleComparisonDTO {
    private List<ScheduleMetricItemDTO> items;
    private Long recommendedScheduleId;
    private Long bestFitnessScheduleId;
    private Long lowestSoftViolationScheduleId;
    private Long bestUtilizationScheduleId;
    private Long fewestDaysScheduleId;
}
