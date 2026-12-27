package com.ess.common.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrorDetail {
    private int row;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String entity;

    private String field;
    private Object rejectedValue;
    private String reason;
}
