package com.ess.modules.constraint.service;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;

import java.time.LocalDate;
import java.util.*;

/** Campus SC-06: count only authoritative REGULAR registrations for both daily scopes. */
public final class DailySubjectLoad {
    public static final int DEFAULT_WEIGHT = 5;
    public static final String DESCRIPTION = "Ưu tiên mỗi sinh viên và mỗi lớp hành chính chỉ thi một môn REGULAR mỗi ngày.";

    public record AdministrativeClass(String faculty, String classGroup) {}
    private record Scope(LocalDate date, String studentCode, AdministrativeClass administrativeClass) {}
    private record EnrollmentKey(String term, String student, String subject) {}
    public record Excess(LocalDate date, boolean administrativeClass, int subjectCount, List<ExamSession> sessions) {}

    public enum Kind { REGULAR, NONREGULAR, UNKNOWN }

    public static final class Classification {
        private final Map<EnrollmentKey, EnrollmentType> types = new HashMap<>();
        private final Set<EnrollmentKey> ambiguous = new HashSet<>();

        private Classification() {}
        public static Classification from(List<StudentEnrollment> enrollments) {
            var result = new Classification();
            for (var enrollment : enrollments) {
                if (enrollment == null) continue;
                var key = key(enrollment.getSemesterId(), enrollment.getStudentCode(), enrollment.getSubjectCode());
                if (key == null) continue;
                if (result.types.containsKey(key) || !Boolean.TRUE.equals(enrollment.getIsEligible())
                        || enrollment.getEnrollmentType() == null) {
                    result.ambiguous.add(key);
                }
                result.types.put(key, enrollment.getEnrollmentType());
            }
            return result;
        }

        public Kind kind(String term, String student, Subject subject) {
            var key = key(term, student, subject == null ? null : subject.getSubjectCode());
            if (key == null || ambiguous.contains(key)) return Kind.UNKNOWN;
            var type = types.get(key);
            return type == null ? Kind.UNKNOWN : type == EnrollmentType.REGULAR ? Kind.REGULAR : Kind.NONREGULAR;
        }

        private static EnrollmentKey key(String term, String student, String subject) {
            String t = known(term), s = known(student), m = known(subject);
            return t == null || s == null || m == null ? null : new EnrollmentKey(t, s, m);
        }
    }

    private static final class Load {
        final Set<String> subjects = new HashSet<>();
        final Set<ExamSession> sessions = new LinkedHashSet<>();
    }
    private final Map<Scope, Load> loads = new LinkedHashMap<>();
    private int unknownRegistrations;
    private int missingClassRegistrations;

    private DailySubjectLoad() {}

    public static DailySubjectLoad from(List<ExamSession> exams, Classification classification) {
        var result = new DailySubjectLoad();
        for (var exam : exams) {
            if (exam.getExamDate() == null || exam.getRegistrations() == null) continue;
            String term = exam.getExamSchedule() == null ? null : exam.getExamSchedule().getAcademicTerm();
            String subject = subjectKey(exam.getSubject());
            for (var registration : exam.getRegistrations()) {
                String student = studentCode(registration.getMssv());
                Kind kind = classification.kind(term, student, exam.getSubject());
                if (kind == Kind.UNKNOWN) {
                    result.unknownRegistrations++;
                    continue;
                }
                if (kind != Kind.REGULAR) continue;
                result.add(new Scope(exam.getExamDate(), student, null), subject, exam);
                var group = administrativeClass(registration.getFaculty(), registration.getClassGroup());
                if (group != null) result.add(new Scope(exam.getExamDate(), null, group), subject, exam);
                else result.missingClassRegistrations++;
            }
        }
        return result;
    }

    public int unknownRegistrations() { return unknownRegistrations; }
    public int missingClassRegistrations() { return missingClassRegistrations; }

    private void add(Scope scope, String subject, ExamSession exam) {
        var load = loads.computeIfAbsent(scope, ignored -> new Load());
        load.subjects.add(subject);
        load.sessions.add(exam);
    }

    public List<Excess> excesses() {
        return loads.entrySet().stream().filter(e -> e.getValue().subjects.size() > 1)
                .map(e -> new Excess(e.getKey().date(), e.getKey().administrativeClass() != null,
                        e.getValue().subjects.size(), List.copyOf(e.getValue().sessions))).toList();
    }

    /** Add one regular subject per known student and known class. Same-subject splits do not increase the penalty. */
    public long addedExcess(LocalDate date, Subject subject, Set<String> regularStudents, Set<AdministrativeClass> regularClasses) {
        String subjectKey = subjectKey(subject);
        if (subjectKey == null) return 0;
        long result = 0;
        for (String code : regularStudents) {
            if (addsExcess(new Scope(date, code, null), subjectKey)) result++;
        }
        for (var group : regularClasses) {
            if (addsExcess(new Scope(date, null, group), subjectKey)) result++;
        }
        return result;
    }

    private boolean addsExcess(Scope scope, String subject) {
        var load = loads.get(scope);
        return load != null && !load.subjects.isEmpty() && !load.subjects.contains(subject);
    }

    public static String studentCode(String value) { return known(value); }

    public static AdministrativeClass administrativeClass(String faculty, String classGroup) {
        String knownFaculty = known(faculty);
        String knownClass = known(classGroup);
        return knownFaculty == null || knownClass == null ? null : new AdministrativeClass(knownFaculty, knownClass);
    }

    private static String known(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return "N/A".equals(normalized) || "UNKNOWN".equals(normalized) ? null : normalized;
    }

    private static String subjectKey(Subject subject) {
        return subject == null ? null : known(subject.getSubjectCode());
    }
}
