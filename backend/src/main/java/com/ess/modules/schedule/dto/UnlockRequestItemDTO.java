package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UnlockRequestItemDTO {
    private Long id;
    private Long scheduleId;
    private String academicTerm;
    private String requestedBy;
    private String reason;
    private String status;
    private String createdAt;
}

