package com.ess.modules.room.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConfirmCleanResponseDTO {
    private boolean confirmed;
    private int totalCheckedRecords;
    private LocalDateTime confirmedAt;
    private String message;
}
