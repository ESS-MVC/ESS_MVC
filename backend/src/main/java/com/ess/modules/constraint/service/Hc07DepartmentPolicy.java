package com.ess.modules.constraint.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.student.entity.Subject;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One mandatory HC-07 policy for Solver, validation, publication and replacement. */
@Component
public class Hc07DepartmentPolicy {
    public static final String UNRESOLVED = "HC07_DEPARTMENT_UNRESOLVED";
    public static final String MISMATCH = "HC07_DEPARTMENT_MISMATCH";
    public static final String API_MODE = "RESPONSIBLE_DEPARTMENT";
    public static final Requirement NOT_APPLICABLE = new Requirement(Rule.NONE, null);

    /** Historical CSV readers are not authoritative for assignment. */
    @FunctionalInterface
    public interface Catalog {
        Long departmentIdFor(String subjectCode);
    }

    /** Historical CSV readers do not supply authoritative teaching or department data. */
    @FunctionalInterface
    public interface TeachingCatalog {
        java.util.Set<String> teacherCodesFor(String subjectCode);
    }

    public enum Rule { NONE, DIFFERENT_DEPARTMENTS, RESPONSIBLE_DEPARTMENT }

    public Requirement resolve(Subject subject) {
        if (SubjectPolicy.isPracticalOrOral(subject)) {
            Long id = subject.getResponsibleDepartmentId();
            return new Requirement(Rule.RESPONSIBLE_DEPARTMENT, validDepartment(id) ? id : null);
        }
        if (subject != null && "ESSAY".equals(SubjectPolicy.parseExamFormat(subject.getExamFormat()))) {
            return new Requirement(Rule.DIFFERENT_DEPARTMENTS, null);
        }
        return NOT_APPLICABLE;
    }

    public Map<Subject, Requirement> resolveAll(List<Subject> subjects) {
        Map<Subject, Requirement> requirements = new LinkedHashMap<>();
        for (Subject subject : subjects) {
            requirements.put(subject, resolve(subject));
        }
        return requirements;
    }

    private static boolean validDepartment(Long id) {
        return id != null && id > 0;
    }

    public record Requirement(Rule rule, Long departmentId) {
        public boolean applies() {
            return rule != Rule.NONE;
        }

        public boolean unresolved() {
            return rule == Rule.RESPONSIBLE_DEPARTMENT && departmentId == null;
        }

        /** Individual eligibility does not by itself establish a valid pair. */
        public boolean matches(Invigilator invigilator) {
            if (!applies()) return true;
            if (invigilator == null || !validDepartment(invigilator.getDepartmentId())) return false;
            return rule == Rule.DIFFERENT_DEPARTMENTS || Objects.equals(departmentId, invigilator.getDepartmentId());
        }

        public boolean matchesPair(Invigilator first, Invigilator second) {
            if (!applies()) return true;
            return matches(first) && matches(second)
                    && first.getId() != null && second.getId() != null
                    && !first.getId().equals(second.getId())
                    && (rule != Rule.DIFFERENT_DEPARTMENTS
                        || !first.getDepartmentId().equals(second.getDepartmentId()));
        }

        /** Staffing capacity for preflight, accounting for the mix needed by essay pairs. */
        public int availableProctors(Collection<Invigilator> roster) {
            Map<Long, Long> departmentByInvigilator = new HashMap<>();
            for (Invigilator invigilator : roster) {
                if (invigilator != null && invigilator.getId() != null && matches(invigilator)) {
                    departmentByInvigilator.putIfAbsent(invigilator.getId(), invigilator.getDepartmentId());
                }
            }
            int count = departmentByInvigilator.size();
            if (!applies() || rule == Rule.RESPONSIBLE_DEPARTMENT) {
                return count;
            }
            Map<Long, Integer> byDepartment = new HashMap<>();
            int largest = 0;
            for (Long department : departmentByInvigilator.values()) {
                largest = Math.max(largest, byDepartment.merge(department, 1, Integer::sum));
            }
            return 2 * Math.min(count / 2, count - largest);
        }

        public String unresolvedMessage(Subject subject) {
            return "[HC-07] Chưa có ID bộ môn phụ trách hợp lệ (V32) cho môn " + subject.getSubjectCode()
                    + ". Kiểm tra Danh mục môn học; không lấy dữ liệu thay thế từ CSV hoặc Khoa.";
        }

        public String mismatchMessage(Subject subject) {
            return "[HC-07] Môn " + subject.getSubjectCode() + (rule == Rule.DIFFERENT_DEPARTMENTS
                    ? " thi tự luận cần hai giám thị có ID bộ môn hợp lệ và khác nhau."
                    : " cần cả hai giám thị thuộc đúng bộ môn phụ trách môn thi (V32).");
        }

        public String requirementLabel() {
            return rule == Rule.DIFFERENT_DEPARTMENTS ? "Hai bộ môn khác nhau (HC-07)" : "Bộ môn phụ trách (HC-07)";
        }
    }
}
