package com.ess.modules.student.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentProfileDTO {
    private String mssv;
    private String fullName;
    private String classGroup;
    private String cohort;
    private String faculty;
    private String major;
    private String email;
    private int totalSubjects;
    private int scheduledSubjects;
    private List<StudentDTO> registrations;
}
