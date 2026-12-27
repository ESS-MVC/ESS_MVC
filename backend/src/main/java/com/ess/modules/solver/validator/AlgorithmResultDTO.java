package com.ess.modules.solver.validator;

import com.ess.modules.solver.optimizer.BottleneckItemDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AlgorithmResultDTO {
    private String jobId;
    private Long scheduleId;
    private List<Long> scheduleIds;
    private String status;
    private double fitnessScore;
    private int hardViolations;
    private double softPenalties;
    private long executionTimeMillis;
    private List<Conflict> remainingConflicts;
    private List<BottleneckItemDTO> bottlenecks;
}
