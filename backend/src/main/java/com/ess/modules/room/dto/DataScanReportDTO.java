package com.ess.modules.room.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DataScanReportDTO {
    private int totalErrors;
    private int roomErrors;
    private int studentErrors;
    private int subjectErrors;
    private int invigilatorErrors;
    private boolean canConfirmClean;
    private List<DataScanIssueDTO> issues;
}
