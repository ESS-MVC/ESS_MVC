package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleSummaryDTO {
    private Long id;
    private String academicTerm;
    private String status;
    private double fitnessScore;
    private boolean locked;
    private LocalDate startDate;
    private LocalDate endDate;
    private long totalSessions;
}
