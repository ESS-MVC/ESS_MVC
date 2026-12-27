package com.ess.modules.room.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataScanIssueDTO {
    private String issueKey;
    private String entityType;
    private Long entityId;
    private int rowNumber;
    private String recordCode;
    private String fieldName;
    private Object currentValue;
    private String reason;
    private String severity;
}
