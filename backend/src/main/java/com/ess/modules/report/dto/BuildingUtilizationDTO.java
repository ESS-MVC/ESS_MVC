package com.ess.modules.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BuildingUtilizationDTO {
    private String building;
    private int usedRooms;
    private int totalSessions;
    private int totalCapacity;
    private double averageUtilization;
}
