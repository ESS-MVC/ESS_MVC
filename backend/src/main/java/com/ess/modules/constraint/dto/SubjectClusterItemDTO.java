package com.ess.modules.constraint.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubjectClusterItemDTO {
    private Long id;
    private String subjectCode;
    private String subjectName;
    private String faculty;
    private String cluster;
    private int targetWeek;
}
