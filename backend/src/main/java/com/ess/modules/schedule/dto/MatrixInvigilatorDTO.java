package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MatrixInvigilatorDTO {
    private Long id;
    private String teacherCode;
    private String fullName;
}
