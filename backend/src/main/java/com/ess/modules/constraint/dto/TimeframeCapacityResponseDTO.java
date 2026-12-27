package com.ess.modules.constraint.dto;

import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TimeframeCapacityResponseDTO {
    private ExamTimeframeConfigDTO config;
    private long validDays;
    private long activeSlotsPerDay;
    private long totalAvailableSlots;
    private boolean shortage;
    private String warningMessage;
}