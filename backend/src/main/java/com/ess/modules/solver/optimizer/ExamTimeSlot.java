package com.ess.modules.solver.optimizer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExamTimeSlot {
    private LocalDate examDate;
    private int slotNumber;
    private int durationMinutes;
    private int bufferMinutes;
    private int weekNumber;
    private String clusterType;
}
