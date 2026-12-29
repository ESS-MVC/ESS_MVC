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

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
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

        return registrationDto(registration.getId(), registration.getMssv(), registration.getFullName(),
                registration.getClassGroup(), registration.getFaculty(), registration.getMajor(),
                subjectCode, subjectName, semesterId, scheduleId, scheduleStatus,
                registration.getSbd(), registration.getSeatNumber(), null);
    }

    /** Scalar projection from StudentRegistrationRepository.findManagementRows. */
    public StudentDTO toManagementRegistrationDTO(Object[] row, ManagementMappingCache cache) {
        return registrationDto((Long) row[0], (String) row[1], (String) row[2],
                (String) row[3], (String) row[4], (String) row[5], (String) row[6],
                (String) row[7], (String) row[8], (Long) row[9], (String) row[10],
                (String) row[11], (Integer) row[12], cache);
    }

    private StudentDTO registrationDto(Long id, String mssv, String fullName, String classGroup,
                                       String faculty, String major, String subjectCode, String subjectName,
                                       String semesterId, Long scheduleId, String scheduleStatus,
                                       String sbd, Integer seatNumber, ManagementMappingCache cache) {
        NameParts nameParts = cache == null ? StudentImportHelper.splitName(fullName) : cache.nameParts(fullName);

        return StudentDTO.builder()
                .id(id)
                .source("REGISTRATION")
                .registrationId(id)
                .semesterId(semesterId)
                .scheduleId(scheduleId)
                .scheduleStatus(scheduleStatus)
                .mssv(mssv)
                .fullName(fullName)
                .middleName(nameParts.middleName())
                .firstName(nameParts.firstName())
                .classGroup(classGroup)
                .cohort(cohortLabel(classGroup, mssv, null, cache))
                .faculty(faculty)
                .major(major)
                .subjectCode(subjectCode)
                .subjectName(subjectName)
                .sbd(sbd)
                .seatNumber(seatNumber != null ? seatNumber : 0)
                .enrollmentType(EnrollmentType.REGULAR)
                .build();
    }

    public StudentDTO toStudentDTO(StudentEnrollment enrollment) {
        if (enrollment == null) {
            return null;
        }

        Student student = enrollment.getStudent();
        return enrollmentDto(enrollment.getId(), enrollment.getStudentCode(), enrollment.getSubjectCode(),
                enrollment.getSubjectName(), enrollment.getSemesterId(), enrollment.getCourseClassCode(),
                enrollment.getSubjectFaculty(), enrollment.getEnrollmentType(), enrollment.getFlagReason(),
                student != null, student != null ? student.getFullName() : null,
                student != null ? student.getMiddleName() : null, student != null ? student.getFirstName() : null,
                student != null ? student.getClassName() : null, student != null ? student.getFaculty() : null,
                student != null ? student.getCohortYear() : null, null);
    }

    /** Scalar projection from StudentEnrollmentRepository.findManagementRows. */
    public StudentDTO toManagementEnrollmentDTO(Object[] row, ManagementMappingCache cache) {
        return enrollmentDto((Long) row[0], (String) row[1], (String) row[2],
                (String) row[3], (String) row[4], (String) row[5], (String) row[6],
                (EnrollmentType) row[7], (String) row[8], row[9] != null, (String) row[10],
                (String) row[11], (String) row[12], (String) row[13], (String) row[14], (Integer) row[15], cache);
    }

    private StudentDTO enrollmentDto(Long id, String studentCode, String subjectCode, String subjectName,
                                     String semesterId, String courseClassCode, String subjectFaculty,
                                     EnrollmentType enrollmentType, String flagReason, boolean hasStudent,
                                     String fullName, String middleName, String firstName,
                                     String studentClassName, String studentFaculty, Integer cohortYear,
                                     ManagementMappingCache cache) {
        if ((middleName == null || firstName == null) && fullName != null) {
            NameParts parts = cache == null ? StudentImportHelper.splitName(fullName) : cache.nameParts(fullName);
            middleName = parts.middleName();
            firstName = parts.firstName();
        }
        String className = hasStudent ? studentClassName : courseClassCode;
        String faculty = hasStudent ? studentFaculty : subjectFaculty;
        EnrollmentType type = enrollmentType != null ? enrollmentType : EnrollmentType.REGULAR;

        return StudentDTO.builder()
                .id(id)
                .source("ENROLLMENT")
                .enrollmentId(id)
                .semesterId(semesterId)
                .mssv(studentCode)
                .fullName(fullName)
                .middleName(middleName)
                .firstName(firstName)
                .classGroup(className)
                .cohort(cohortLabel(className, studentCode, cohortYear, cache))
                .faculty(faculty)
                .subjectCode(subjectCode)
                .subjectName(subjectName)
                .enrollmentType(type)
                .isRetake(type == EnrollmentType.RETAKE)
                .isAccelerated(type == EnrollmentType.ADVANCED)
                .isCrossEnrolled(type == EnrollmentType.COMPOSITE)
                .note(flagReason)
                .build();
    }

    private String cohortLabel(String classGroup, String mssv, Integer cohortYear, ManagementMappingCache cache) {
        return cache == null ? resolveCohortLabel(classGroup, mssv, cohortYear)
                : cache.cohortLabel(classGroup, mssv, cohortYear);
    }

    /** One management query only. Cache exact function inputs, never student identity alone. */
    public final class ManagementMappingCache {
        private static final int MAX_ENTRIES = 32_768;
        private final Map<String, NameParts> names = new HashMap<>();
        private final Map<CohortKey, Optional<String>> cohorts = new HashMap<>();

        private record CohortKey(String classGroup, String mssv, Integer cohortYear) {}

        private NameParts nameParts(String fullName) {
            NameParts hit = names.get(fullName);
            if (hit != null) return hit;
            NameParts result = StudentImportHelper.splitName(fullName);
            if (names.size() < MAX_ENTRIES) names.put(fullName, result);
            return result;
        }

        private String cohortLabel(String classGroup, String mssv, Integer cohortYear) {
            CohortKey key = new CohortKey(classGroup, mssv, cohortYear);
            Optional<String> hit = cohorts.get(key);
            if (hit != null) return hit.orElse(null);
            String result = resolveCohortLabel(classGroup, mssv, cohortYear);
            if (cohorts.size() < MAX_ENTRIES) cohorts.put(key, Optional.ofNullable(result));
            return result;
        }
    }

    public ManagementMappingCache newManagementMappingCache() {
        return new ManagementMappingCache();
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
