package com.ess.modules.room.dto;

import com.ess.common.dto.ErrorDetail;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ValidationReportDTO {

    @JsonProperty("isValid")
    private boolean isValid;

    private int totalErrors;
    private int totalRecordsScanned;
    private long scanDurationMs;
    private LocalDateTime scannedAt;
    private Map<String, Integer> errorsByEntity;
    private List<ErrorDetail> errors;

    @JsonProperty("isValid")
    public boolean isValid() {
        return isValid;
    }

    @JsonProperty("isValid")
    public void setValid(boolean valid) {
        this.isValid = valid;
    }
}
