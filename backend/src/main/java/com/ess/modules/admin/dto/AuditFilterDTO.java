package com.ess.modules.admin.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditFilterDTO {
    private Long userId;
    private String action;
    private String keyword;
    private LocalDateTime fromDate;
    private LocalDateTime toDate;
}
