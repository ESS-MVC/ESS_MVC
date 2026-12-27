package com.ess.modules.student.dto;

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
public class StudentExcelRowDto {
    private Integer stt;
    private String studentCode;
    private String fullName;
    private String middleName;
    private String firstName;
    private String dateOfBirthStr;
    private String gender;
    private String className;
    private String faculty;
    private String subjectCode;
    private String subjectName;
    private String courseClassCode;
}
