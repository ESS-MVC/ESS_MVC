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
    private Integer actualStudents;
    private Integer shortage;

    public boolean isWarning() {
        return "CONFLICTING".equals(requiredType) || (shortage != null && shortage > 0);
    }
}
