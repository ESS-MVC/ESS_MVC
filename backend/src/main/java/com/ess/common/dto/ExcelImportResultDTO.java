package com.ess.common.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExcelImportResultDTO {
    private int totalRows;
    private int importedRows;
    private int failedRows;
    private List<ErrorDetail> errors;
}
