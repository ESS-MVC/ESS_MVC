package com.ess.modules.student.dto;

import com.ess.common.dto.ErrorDetail;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentImportResultResponse {

    private int totalRows;
    private int importedRows;
    private int failedRows;

    @Builder.Default
    private List<ErrorDetail> errors = new ArrayList<>();
}
