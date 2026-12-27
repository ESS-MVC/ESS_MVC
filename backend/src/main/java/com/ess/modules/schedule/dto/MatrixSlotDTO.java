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
public class MatrixSlotDTO {
    private LocalDate examDate;
    private int timeSlot;
    private String label;
    private String timeRange;
}
