package com.ess.modules.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DailySlotStatDTO {
    private LocalDate examDate;
    private int slot1Count;
    private int slot2Count;
    private int slot3Count;
    private int slot4Count;
    private int totalSessions;
    private int totalStudents;
}
