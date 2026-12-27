package com.ess.modules.portal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Reminder24hHistoryItemDTO {
    private Long id;
    private String recipientEmail;
    private String examLabel;
    private String sentAt;
    private String status;
}
