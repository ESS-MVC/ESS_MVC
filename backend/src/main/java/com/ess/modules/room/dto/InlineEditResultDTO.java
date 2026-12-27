package com.ess.modules.room.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InlineEditResultDTO {
    private String entityType;
    private Long entityId;
    private String fieldName;
    private Object newValue;
    private boolean valid;
    private String message;
    private int remainingErrors;
}
