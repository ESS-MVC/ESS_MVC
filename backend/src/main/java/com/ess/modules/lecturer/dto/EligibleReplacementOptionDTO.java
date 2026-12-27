package com.ess.modules.lecturer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EligibleReplacementOptionDTO {
    private Long id;
    private String teacherCode;
    private String fullName;
    private String facultyName;
    private int currentDutyCount;
}

