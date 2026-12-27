package com.ess.modules.portal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmailQueueLogItemDTO {
    private Long id;
    private String recipientEmail;
    private String subject;
    private String status;
    private String errorMessage;
    private int retryCount;
    private String updatedAt;
}
