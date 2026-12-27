package com.ess.modules.student.dto;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.helper.StudentImportHelper.NameParts;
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
public class StudentEnrollmentResponse {

    private Long id;
    private String studentCode;
    private String studentName;
    private String middleName;
    private String firstName;
    private String studentClass;
    private String studentFaculty;
    private String subjectCode;
    private String subjectName;
    private String subjectFaculty;
    private String courseClassCode;
    private String semesterId;
    private EnrollmentType enrollmentType;
    private String flagReason;
    private Boolean isManuallyOverridden;
    private Boolean isEligible;

    public static StudentEnrollmentResponse from(StudentEnrollment enrollment) {
        String fullName = null;
        String middleName = null;
        String firstName = null;
        String className = null;
        String faculty = null;
        if (enrollment.getStudent() != null) {
            fullName = enrollment.getStudent().getFullName();
            middleName = enrollment.getStudent().getMiddleName();
            firstName = enrollment.getStudent().getFirstName();
            if ((middleName == null || firstName == null) && fullName != null) {
                NameParts parts = StudentImportHelper.splitName(fullName);
                middleName = parts.middleName();
                firstName = parts.firstName();
            }
            className = enrollment.getStudent().getClassName();
            faculty = enrollment.getStudent().getFaculty();
        }

        return StudentEnrollmentResponse.builder()
                .id(enrollment.getId())
                .studentCode(enrollment.getStudentCode())
                .studentName(fullName)
                .middleName(middleName)
                .firstName(firstName)
                .studentClass(className)
                .studentFaculty(faculty)
                .subjectCode(enrollment.getSubjectCode())
                .subjectName(enrollment.getSubjectName())
                .subjectFaculty(enrollment.getSubjectFaculty())
                .courseClassCode(enrollment.getCourseClassCode())
                .semesterId(enrollment.getSemesterId())
                .enrollmentType(enrollment.getEnrollmentType())
                .flagReason(enrollment.getFlagReason())
                .isManuallyOverridden(enrollment.getIsManuallyOverridden())
                .isEligible(enrollment.getIsEligible())
                .build();
    }
}
