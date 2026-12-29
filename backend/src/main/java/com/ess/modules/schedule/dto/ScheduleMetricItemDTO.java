package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Set;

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
    /** Saved policy snapshot; unknown mode stays null instead of being interpreted as MCQ1. */
    private Integer policyVersion;
    private Integer mcqProctors;

    /** Distinguish a measured zero from a placeholder in the comparison view. */
    @JsonIgnore
    @Builder.Default
    private Set<DisplayMetric> unavailableDisplayMetrics = Set.of();

    public enum DisplayMetric {
        FITNESS, SOFT_VIOLATIONS, CONSECUTIVE_EXAMS, INVIGILATOR_DEVIATION, ROOM_UTILIZATION, EXAM_DAYS
    }
}
