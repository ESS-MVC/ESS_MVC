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
public class Reminder24hSummaryDTO {
    private Integer sentCount;
    private long sentTodayCount;
    private String lastScanAt;
    private List<Reminder24hHistoryItemDTO> history;
}
