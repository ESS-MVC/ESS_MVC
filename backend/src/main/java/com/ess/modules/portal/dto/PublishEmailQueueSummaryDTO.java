package com.ess.modules.portal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PublishEmailQueueSummaryDTO {
    private long sentCount;
    private long pendingCount;
    private long failedCount;
    private List<EmailQueueLogItemDTO> recentLogs;
}
