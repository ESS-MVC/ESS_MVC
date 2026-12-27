package com.ess.modules.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvigilatorWorkloadDTO {
    private Long invigilatorId;
    private String teacherCode;
    private String fullName;
    private int assignedSessions;
    private int maxDutySlots;
    private double loadPercentage;
    private String workloadStatus;
}
