package com.ess.modules.student.mapper;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.helper.StudentImportHelper.NameParts;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class StudentMapper {

    private static final Pattern K_COHORT_PATTERN = Pattern.compile("(?i)\\bK(\\d{2,3})");
    private static final Pattern D_COHORT_PATTERN = Pattern.compile("(?i)\\bD(\\d{2})");

    public StudentDTO toStudentDTO(StudentRegistration registration) {
        if (registration == null) {
            return null;
        }

        String subjectCode = null;
        String subjectName = null;
        String semesterId = null;
        Long scheduleId = null;
        String scheduleStatus = null;
        if (registration.getExamSession() != null) {
            if (registration.getExamSession().getSubject() != null) {
                subjectCode = registration.getExamSession().getSubject().getSubjectCode();
                subjectName = registration.getExamSession().getSubject().getSubjectName();
            }
            if (registration.getExamSession().getExamSchedule() != null) {
                semesterId = registration.getExamSession().getExamSchedule().getAcademicTerm();
                scheduleId = registration.getExamSession().getExamSchedule().getId();
                scheduleStatus = registration.getExamSession().getExamSchedule().getStatus();
            }
        }

        NameParts nameParts = StudentImportHelper.splitName(registration.getFullName());

        return StudentDTO.builder()
                .id(registration.getId())
                .source("REGISTRATION")
                .registrationId(registration.getId())
                .semesterId(semesterId)
                .scheduleId(scheduleId)
                .scheduleStatus(scheduleStatus)
                .mssv(registration.getMssv())
                .fullName(registration.getFullName())
                .middleName(nameParts.middleName())
                .firstName(nameParts.firstName())
                .classGroup(registration.getClassGroup())
                .cohort(resolveCohortLabel(registration.getClassGroup(), registration.getMssv(), null))
                .faculty(registration.getFaculty())
                .major(registration.getMajor())
                .subjectCode(subjectCode)
                .subjectName(subjectName)
                .sbd(registration.getSbd())
                .seatNumber(registration.getSeatNumber() != null ? registration.getSeatNumber() : 0)
                .enrollmentType(EnrollmentType.REGULAR)
                .build();
    }

    public StudentDTO toStudentDTO(StudentEnrollment enrollment) {
        if (enrollment == null) {
            return null;
        }

        Student student = enrollment.getStudent();
        String fullName = student != null ? student.getFullName() : null;
        String middleName = student != null ? student.getMiddleName() : null;
        String firstName = student != null ? student.getFirstName() : null;
        if ((middleName == null || firstName == null) && fullName != null) {
            NameParts parts = StudentImportHelper.splitName(fullName);
            middleName = parts.middleName();
            firstName = parts.firstName();
        }
        String className = student != null ? student.getClassName() : enrollment.getCourseClassCode();
        String faculty = student != null ? student.getFaculty() : enrollment.getSubjectFaculty();
        Integer cohortYear = student != null ? student.getCohortYear() : null;

        EnrollmentType type = enrollment.getEnrollmentType() != null ? enrollment.getEnrollmentType() : EnrollmentType.REGULAR;

        return StudentDTO.builder()
                .id(enrollment.getId())
                .source("ENROLLMENT")
                .enrollmentId(enrollment.getId())
                .semesterId(enrollment.getSemesterId())
                .mssv(enrollment.getStudentCode())
                .fullName(fullName)
                .middleName(middleName)
                .firstName(firstName)
                .classGroup(className)
                .cohort(resolveCohortLabel(className, enrollment.getStudentCode(), cohortYear))
                .faculty(faculty)
                .subjectCode(enrollment.getSubjectCode())
                .subjectName(enrollment.getSubjectName())
                .enrollmentType(type)
                .isRetake(type == EnrollmentType.RETAKE)
                .isAccelerated(type == EnrollmentType.ADVANCED)
                .isCrossEnrolled(type == EnrollmentType.COMPOSITE)
                .note(enrollment.getFlagReason())
                .build();
    }

    public StudentEnrollmentResponse toEnrollmentResponse(StudentEnrollment enrollment) {
        return StudentEnrollmentResponse.from(enrollment);
    }

    public String resolveCohortLabel(String classGroup, String mssv, Integer cohortYear) {
        if (cohortYear != null && cohortYear > 0 && cohortYear < 100) {
            return "K" + cohortYear;
        }
        if (classGroup != null) {
            Matcher kMatcher = K_COHORT_PATTERN.matcher(classGroup);
            if (kMatcher.find()) {
                return "K" + kMatcher.group(1);
            }
            Matcher dMatcher = D_COHORT_PATTERN.matcher(classGroup);
            if (dMatcher.find()) {
                return "D" + dMatcher.group(1);
            }
        }
        if (cohortYear != null && cohortYear >= 1900) {
            return String.valueOf(cohortYear);
        }
        if (mssv != null) {
            String trimmed = mssv.trim();
            if (trimmed.length() >= 2 && Character.isDigit(trimmed.charAt(0)) && Character.isDigit(trimmed.charAt(1))) {
                return "K" + trimmed.substring(0, 2);
            }
        }
        return null;
    }
}
