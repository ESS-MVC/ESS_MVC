package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.fasterxml.jackson.annotation.JsonProperty;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleMetricItemDTO {
    private Long scheduleId;
    private String academicTerm;
    private String status;
    private double fitnessScore;
    private int softViolationCount;
    private int studentConsecutiveExams;
    private double invigilatorLoadDeviation;
    private double averageRoomUtilization;
    private int totalExamDays;
    @JsonProperty("isOfficial")
    private boolean official;
    private int totalSessions;
}
