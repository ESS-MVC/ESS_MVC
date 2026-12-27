package com.ess.modules.student.dto;

import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubjectResourceWarningDTO {
    private Long subjectId;
    private String subjectCode;
    private String subjectName;
    private String requiredType;
    private int expectedStudents;
    private int availableCapacity;
    private int shortage;
}
