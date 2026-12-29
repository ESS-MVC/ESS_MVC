package com.ess.modules.room.dto;

import com.ess.common.dto.ErrorDetail;

import java.util.List;
import java.util.Map;

/** Immutable validation result: no persistence entities, workbook handles or callbacks. */
public record WorkbookValidation(int totalRows, Map<String,Integer> columns, List<Issue> issues) {
    public WorkbookValidation {
        columns = Map.copyOf(columns);
        issues = List.copyOf(issues);
    }

    public static WorkbookValidation from(int totalRows, Map<String,Integer> columns, List<ErrorDetail> errors) {
        return new WorkbookValidation(totalRows, columns, errors.stream().map(Issue::from).toList());
    }

    public boolean clean() { return totalRows > 0 && issues.isEmpty(); }
    public int failedRows() { return (int) issues.stream().map(Issue::row).distinct().count(); }
    public List<ErrorDetail> errors() { return issues.stream().map(Issue::toError).toList(); }

    public record Issue(int row, String entity, String field, String rejectedValue, String reason) {
        private static Issue from(ErrorDetail error) {
            return new Issue(error.getRow(), error.getEntity(), error.getField(),
                    error.getRejectedValue() == null ? null : error.getRejectedValue().toString(), error.getReason());
        }
        private ErrorDetail toError() {
            return ErrorDetail.builder().row(row).entity(entity).field(field).rejectedValue(rejectedValue).reason(reason).build();
        }
    }
}
