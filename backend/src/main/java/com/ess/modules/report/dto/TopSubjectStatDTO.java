package com.ess.modules.report.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopSubjectStatDTO {
    private Long subjectId;
    private String subjectCode;
    private String subjectName;
    private int roomCount;
    private int totalStudents;
}
