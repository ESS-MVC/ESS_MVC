package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InlineEditDTO {
    private String entityType; // ROOM, SUBJECT, INVIGILATOR, STUDENT
    private Long entityId;
    private String fieldName;
    private Object newValue;
}
