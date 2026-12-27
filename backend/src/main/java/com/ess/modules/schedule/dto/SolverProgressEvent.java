package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SolverProgressEvent {
    private String jobId;
    private int percent;
    private String currentStep;
    private long elapsedSeconds;
    private long estimatedRemainingSeconds;
    private String status;
    private String errorMessage;
}
