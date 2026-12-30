package com.ess.modules.student.service.helper;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class StudentFlagClassifier {

    private static final Pattern K_COHORT_PATTERN = Pattern.compile("(?i)(?:^|[^A-Z0-9])K(\\d{2,3})");
    private static final Pattern D_COHORT_PATTERN = Pattern.compile("(?i)(?:^|[^A-Z0-9])D(\\d{2})");
    private static final Pattern CODE_PREFIX_PATTERN = Pattern.compile("^(\\d{2})\\d{4,8}$");
    private static final Pattern MAJOR_CODE_PATTERN = Pattern.compile(
            "(?i)(?:^|[^A-Z0-9]|CQ)(CNTT|KTPM|HTTT|KHMT|ATTT|QTKD|TCNH|KETOAN|SPTH|SPTN|LUAT|NNA|KT|CN)(?:\\d*|[^A-Z0-9]|$)"
    );

    private final Integer configuredReferenceCohort;

    public StudentFlagClassifier(
            @Value("${app.academic.current-cohort:#{null}}") Integer configuredReferenceCohort) {
        this.configuredReferenceCohort = configuredReferenceCohort;
    }

    public StudentFlagClassifier() {
        this(null);
    }

    public enum CohortScheme {
        K_COHORT,
        ADMISSION_YEAR
    }

    public record CohortToken(CohortScheme scheme, int value) {
        public String formatLabel() {
            if (scheme == CohortScheme.K_COHORT) {
                return "K" + value;
            }
            if (value >= 2000 && value <= 2099) {
                return "D" + String.format("%02d", value - 2000);
            }
            return String.valueOf(value);
        }
    }

    public record ClassificationResult(EnrollmentType enrollmentType, String flagReason) {
    }

    public ClassificationResult classifyEnrollment(StudentEnrollment enrollment) {
        Student student = enrollment.getStudent();
        CohortToken studentCohort = extractStudentCohort(student);
        CohortToken courseCohort = extractCourseCohort(enrollment.getCourseClassCode(), enrollment.getSubjectCode());
        String studentFaculty = student != null ? student.getFaculty() : null;
        String subjectFaculty = enrollment.getSubjectFaculty();

        if (studentCohort != null && courseCohort != null && studentCohort.scheme() == courseCohort.scheme()) {
            if (studentCohort.value() < courseCohort.value()) {
                return new ClassificationResult(
                        EnrollmentType.RETAKE,
                        "Sinh viên " + studentCohort.formatLabel() + " học lại môn của khóa " + courseCohort.formatLabel()
                );
            }
            if (studentCohort.value() > courseCohort.value()) {
                return new ClassificationResult(
                        EnrollmentType.ADVANCED,
                        "Sinh viên " + studentCohort.formatLabel() + " học vượt môn của khóa " + courseCohort.formatLabel()
                );
            }
        }

        if (isDifferentFaculty(studentFaculty, subjectFaculty)) {
            String reason = (studentFaculty != null && subjectFaculty != null)
                    ? "Sinh viên " + studentFaculty + " học ghép lớp học phần của " + subjectFaculty
                    : "Sinh viên học ghép lớp học phần khác khoa";
            return new ClassificationResult(EnrollmentType.COMPOSITE, reason);
        }

        // Fall back to major/department prefix comparison between student class and course class when subjectFaculty is absent
        if (subjectFaculty == null || subjectFaculty.isBlank()) {
            String studentClass = student != null ? student.getClassName() : null;
            String courseClassCode = enrollment.getCourseClassCode();
            if (isDifferentMajorByClassCodes(studentClass, courseClassCode)) {
                return new ClassificationResult(
                        EnrollmentType.COMPOSITE,
                        "Sinh viên lớp " + studentClass + " học ghép lớp học phần khác ngành (" + courseClassCode + ")"
                );
            }
        }

        return new ClassificationResult(EnrollmentType.REGULAR, "Sinh viên học đúng lộ trình chính khóa");
    }

    /**
     * Dynamically classifies registration DTOs using cohort mode/config and per-subject host faculty
     * instead of hardcoding any fixed faculty name or subject prefix.
     */
    public List<StudentDTO> classifyStudentDTOs(List<StudentDTO> studentList, Map<String, Subject> subjectsByCode) {
        return classifyStudentDTOs(studentList, generalSubjectFromCatalog(subjectsByCode),
                this::extractDtoCohort, this::cleanFacultyName, false);
    }

    /** Same classification and tie iteration; request-local normalization and compact frequency aggregation. */
    public List<StudentDTO> classifyManagementStudentDTOs(List<StudentDTO> studentList,
                                                          Map<String, Subject> subjectsByCode) {
        return classifyManagementStudentDTOs(studentList, generalSubjectFromCatalog(subjectsByCode));
    }

    public List<StudentDTO> classifyManagementStudentDTOsWithGeneralFlags(List<StudentDTO> studentList,
                                                                           Map<String, Boolean> generalFlags) {
        return classifyManagementStudentDTOs(studentList,
                code -> generalFlags != null && Boolean.TRUE.equals(generalFlags.get(code)));
    }

    private static Predicate<String> generalSubjectFromCatalog(Map<String, Subject> subjectsByCode) {
        return code -> {
            Subject subject = subjectsByCode == null ? null : subjectsByCode.get(code);
            return subject != null && subject.isGeneral();
        };
    }

    private List<StudentDTO> classifyManagementStudentDTOs(List<StudentDTO> studentList,
                                                           Predicate<String> isGeneralSubject) {
        record CohortKey(String cohort, String classGroup, String mssv) {}
        record FacultyKey(String faculty, Locale locale) {}
        Map<CohortKey, Optional<CohortToken>> cohorts = new HashMap<>();
        Map<FacultyKey, String> faculties = new HashMap<>();
        Function<StudentDTO, CohortToken> cohortReader = dto -> {
            var key = new CohortKey(dto.getCohort(), dto.getClassGroup(), dto.getMssv());
            Optional<CohortToken> hit = cohorts.get(key);
            if (hit != null) return hit.orElse(null);
            CohortToken value = extractDtoCohort(dto);
            if (cohorts.size() < 32_768) cohorts.put(key, Optional.ofNullable(value));
            return value;
        };
        Function<String, String> facultyReader = faculty -> {
            var key = new FacultyKey(faculty, Locale.getDefault());
            String hit = faculties.get(key);
            if (hit != null) return hit;
            String value = cleanFacultyName(faculty);
            if (faculties.size() < 4_096) faculties.put(key, value);
            return value;
        };
        return classifyStudentDTOs(studentList, isGeneralSubject, cohortReader, facultyReader, true);
    }

    private List<StudentDTO> classifyStudentDTOs(List<StudentDTO> studentList, Predicate<String> isGeneralSubject,
                                                 Function<StudentDTO, CohortToken> cohortReader,
                                                 Function<String, String> facultyReader, boolean compactFaculty) {
        if (studentList == null || studentList.isEmpty()) {
            return studentList;
        }

        Integer referenceCohort = resolveReferenceCohort(studentList, cohortReader);
        Map<String, String> subjectHostFaculties = compactFaculty
                ? resolveCompactHostFacultiesBySubject(studentList, facultyReader)
                : resolveHostFacultiesBySubject(studentList, facultyReader);
        String batchHostFaculty = compactFaculty
                ? resolveCompactBatchHostFaculty(studentList, facultyReader)
                : findDominantValue(studentList.stream()
                .map(StudentDTO::getFaculty)
                .map(facultyReader)
                .filter(s -> !s.isEmpty())
                .toList());

        for (StudentDTO dto : studentList) {
            if (dto.isRetake() || dto.isAccelerated() || dto.isCrossEnrolled()) {
                syncEnrollmentType(dto);
                continue;
            }

            CohortToken studentCohort = cohortReader.apply(dto);
            if (studentCohort != null && referenceCohort != null && studentCohort.scheme() == CohortScheme.K_COHORT) {
                if (studentCohort.value() < referenceCohort) {
                    dto.setRetake(true);
                } else if (studentCohort.value() > referenceCohort) {
                    dto.setAccelerated(true);
                }
            }

            if (!dto.isRetake() && dto.getSubjectCode() != null && isGeneralSubject.test(dto.getSubjectCode())
                    && studentCohort != null && referenceCohort != null && studentCohort.value() < referenceCohort) {
                dto.setRetake(true);
            }

            String studentFacultyClean = facultyReader.apply(dto.getFaculty());
            if (!studentFacultyClean.isEmpty()) {
                String expectedFaculty = dto.getSubjectCode() != null
                        ? subjectHostFaculties.getOrDefault(dto.getSubjectCode(), batchHostFaculty)
                        : batchHostFaculty;
                if (expectedFaculty != null && !expectedFaculty.isEmpty()
                        && !studentFacultyClean.equalsIgnoreCase(expectedFaculty)) {
                    dto.setCrossEnrolled(true);
                }
            }

            syncEnrollmentType(dto);
        }
        return studentList;
    }

    private void syncEnrollmentType(StudentDTO dto) {
        if (dto.isRetake()) {
            dto.setEnrollmentType(EnrollmentType.RETAKE);
        } else if (dto.isAccelerated()) {
            dto.setEnrollmentType(EnrollmentType.ADVANCED);
        } else if (dto.isCrossEnrolled()) {
            dto.setEnrollmentType(EnrollmentType.COMPOSITE);
        } else {
            dto.setEnrollmentType(EnrollmentType.REGULAR);
        }
    }

    public boolean isDifferentMajorByClassCodes(String studentClassName, String courseClassCode) {
        String studentMajor = extractMajorCode(studentClassName);
        String courseMajor = extractMajorCode(courseClassCode);
        return studentMajor != null && courseMajor != null && !studentMajor.equals(courseMajor);
    }

    public String extractMajorCode(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = MAJOR_CODE_PATTERN.matcher(text.trim());
        if (matcher.find()) {
            String token = matcher.group(1).toUpperCase(Locale.ROOT);
            return "CN".equals(token) ? "CNTT" : token;
        }
        return null;
    }

    public CohortToken extractStudentCohort(Student student) {
        if (student == null) {
            return null;
        }

        // Prefer normalized cohortYear before parsing className (fixes prefixes like D23CQCN01 overriding explicit cohort)
        Integer explicitYear = student.getCohortYear();
        if (explicitYear != null) {
            if (explicitYear > 0 && explicitYear < 100) {
                return new CohortToken(CohortScheme.K_COHORT, explicitYear);
            }
            if (explicitYear >= 2000 && explicitYear <= 2099) {
                return new CohortToken(CohortScheme.ADMISSION_YEAR, explicitYear);
            }
        }

        CohortToken fromClass = extractCohortFromText(student.getClassName());
        if (fromClass != null) {
            return fromClass;
        }

        return extractCohortFromStudentCode(student.getStudentCode());
    }

    public CohortToken extractCourseCohort(String courseClassCode, String subjectCode) {
        CohortToken fromCourse = extractCohortFromText(courseClassCode);
        if (fromCourse != null) {
            return fromCourse;
        }
        return extractCohortFromText(subjectCode);
    }

    public boolean isDifferentFaculty(String studentFaculty, String subjectFaculty) {
        String sf = cleanFacultyName(studentFaculty);
        String subf = cleanFacultyName(subjectFaculty);
        return !sf.isEmpty() && !subf.isEmpty() && !sf.equalsIgnoreCase(subf);
    }

    public String cleanFacultyName(String faculty) {
        if (faculty == null) {
            return "";
        }
        return faculty.toLowerCase()
                .replaceAll("(?i)\\bkhoa\\s*", "")
                .replaceAll("(?i)\\bviện\\s*", "")
                .trim();
    }

    private CohortToken extractDtoCohort(StudentDTO dto) {
        CohortToken fromLabel = extractCohortFromText(dto.getCohort());
        if (fromLabel != null) {
            return fromLabel;
        }
        CohortToken fromClass = extractCohortFromText(dto.getClassGroup());
        if (fromClass != null) {
            return fromClass;
        }
        return extractCohortFromStudentCode(dto.getMssv());
    }

    private CohortToken extractCohortFromText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher kMatcher = K_COHORT_PATTERN.matcher(text);
        if (kMatcher.find()) {
            return new CohortToken(CohortScheme.K_COHORT, Integer.parseInt(kMatcher.group(1)));
        }
        Matcher dMatcher = D_COHORT_PATTERN.matcher(text);
        if (dMatcher.find()) {
            return new CohortToken(CohortScheme.ADMISSION_YEAR, 2000 + Integer.parseInt(dMatcher.group(1)));
        }
        return null;
    }

    private CohortToken extractCohortFromStudentCode(String studentCode) {
        if (studentCode == null) {
            return null;
        }
        String code = studentCode.trim();
        Matcher prefixMatcher = CODE_PREFIX_PATTERN.matcher(code);
        if (prefixMatcher.find()) {
            int prefix = Integer.parseInt(prefixMatcher.group(1));
            if (prefix != 19 && prefix != 20) {
                return new CohortToken(CohortScheme.K_COHORT, prefix);
            }
        }
        return null;
    }

    private Integer resolveReferenceCohort(List<StudentDTO> studentList, Function<StudentDTO, CohortToken> cohortReader) {
        if (configuredReferenceCohort != null && configuredReferenceCohort > 0) {
            return configuredReferenceCohort;
        }
        Map<Integer, Integer> frequency = new HashMap<>();
        for (StudentDTO dto : studentList) {
            CohortToken token = cohortReader.apply(dto);
            if (token != null && token.scheme() == CohortScheme.K_COHORT) {
                frequency.merge(token.value(), 1, Integer::sum);
            }
        }
        if (frequency.isEmpty()) {
            return null;
        }
        return frequency.entrySet().stream()
                .max(Comparator.<Map.Entry<Integer, Integer>>comparingInt(Map.Entry::getValue)
                        .thenComparingInt(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private Map<String, String> resolveHostFacultiesBySubject(List<StudentDTO> studentList, Function<String, String> facultyReader) {
        Map<String, List<String>> grouped = new HashMap<>();
        for (StudentDTO dto : studentList) {
            String subjectCode = dto.getSubjectCode();
            String cleanFaculty = facultyReader.apply(dto.getFaculty());
            if (subjectCode != null && !subjectCode.isBlank() && !cleanFaculty.isEmpty()) {
                grouped.computeIfAbsent(subjectCode, k -> new java.util.ArrayList<>()).add(cleanFaculty);
            }
        }
        Map<String, String> result = new HashMap<>();
        grouped.forEach((subjectCode, faculties) -> Optional.ofNullable(findDominantValue(faculties))
                .ifPresent(host -> result.put(subjectCode, host)));
        return result;
    }

    /**
     * Count management faculties in encounter order instead of retaining one list entry per row.
     * Default HashMap and the same dominant selector preserve the legacy tie behavior.
     */
    private Map<String, String> resolveCompactHostFacultiesBySubject(List<StudentDTO> studentList,
                                                                    Function<String, String> facultyReader) {
        Map<String, Map<String, Integer>> grouped = new HashMap<>();
        for (StudentDTO dto : studentList) {
            String subjectCode = dto.getSubjectCode();
            String cleanFaculty = facultyReader.apply(dto.getFaculty());
            if (subjectCode != null && !subjectCode.isBlank() && !cleanFaculty.isEmpty()) {
                grouped.computeIfAbsent(subjectCode, key -> new HashMap<>())
                        .merge(cleanFaculty, 1, Integer::sum);
            }
        }
        Map<String, String> result = new HashMap<>();
        grouped.forEach((subjectCode, counts) -> Optional.ofNullable(dominantFromCounts(counts))
                .ifPresent(host -> result.put(subjectCode, host)));
        return result;
    }

    private String resolveCompactBatchHostFaculty(List<StudentDTO> studentList,
                                                    Function<String, String> facultyReader) {
        Map<String, Integer> counts = new HashMap<>();
        for (StudentDTO dto : studentList) {
            String cleanFaculty = facultyReader.apply(dto.getFaculty());
            if (!cleanFaculty.isEmpty()) {
                counts.merge(cleanFaculty, 1, Integer::sum);
            }
        }
        return dominantFromCounts(counts);
    }

    private String findDominantValue(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        Map<String, Integer> counts = new HashMap<>();
        for (String val : values) {
            if (Objects.nonNull(val) && !val.isEmpty()) {
                counts.merge(val, 1, Integer::sum);
            }
        }
        return dominantFromCounts(counts);
    }

    private String dominantFromCounts(Map<String, Integer> counts) {
        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }
}

