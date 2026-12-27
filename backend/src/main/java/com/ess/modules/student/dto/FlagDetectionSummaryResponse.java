package com.ess.modules.student.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FlagDetectionSummaryResponse {

    private String semesterId;
    private int totalProcessed;
    private long regularCount;
    private long retakeCount;
    private long advancedCount;
    private long compositeCount;
    private long manuallyOverriddenCount;
    private String message;
}
