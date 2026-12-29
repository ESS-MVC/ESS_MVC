package com.ess.mvc.schedule;

import com.ess.modules.constraint.service.ExamStaffingPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/** MVC-only display projection: identity comes solely from the saved V33 snapshot columns. */
@Service
@RequiredArgsConstructor
public class ScheduleSnapshotPresentation {
    private final NamedParameterJdbcTemplate jdbc;

    public record ScheduleScope(long scheduleId, int policyVersion, Long facultyId, String facultyDisplay,
                                long sectionCount, long directTeacherCount) {
        public boolean legacy() { return policyVersion == 1; }
        public boolean supported() { return ExamStaffingPolicy.isSupportedPolicyVersion(policyVersion); }
        public boolean campus() { return supported() && !legacy(); }
        public String staffingLabel() {
            return supported() ? ExamStaffingPolicy.mcqProctorsForPolicyVersion(policyVersion) + " giám thị trắc nghiệm/phòng"
                    : "V" + policyVersion + " · Chính sách chưa được hỗ trợ";
        }
        public String label() {
            if (!supported()) return "V" + policyVersion + " · Chính sách chưa được hỗ trợ";
            if (legacy()) return "V1 · Chưa lưu phạm vi khoa";
            if (facultyId == null) return "V" + policyVersion + " · Toàn trường";
            return "V" + policyVersion + " · " + identity(facultyId, facultyDisplay);
        }
    }

    public record SessionScope(long sessionId, Long facultyId, String facultyDisplay,
                               Long sectionId, String sectionCode, Long directTeacherId,
                               String teacherCode, String teacherName, Long departmentId, Long teachingRevision) {
        public String facultyLabel() { return identity(facultyId, facultyDisplay); }
        public String sectionLabel() { return identity(sectionId, sectionCode); }
        public String directTeacherLabel() {
            return identity(directTeacherId, combine(teacherCode, teacherName));
        }
    }

    @Transactional(readOnly = true)
    public Map<Long, ScheduleScope> scheduleScopes(Collection<Long> scheduleIds) {
        if (scheduleIds == null || scheduleIds.isEmpty()) return Map.of();
        List<Long> ids = scheduleIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, ScheduleScope> result = new HashMap<>();
        // Batch bounded lists rather than per-row or per-session queries.
        for (int from = 0; from < ids.size(); from += 400) {
            List<Long> chunk = ids.subList(from, Math.min(ids.size(), from + 400));
            var rows = jdbc.query("""
                    SELECT es.id, es.policy_version, es.organizing_faculty_id, f.code AS faculty_code, f.name AS faculty_name,
                           COALESCE(z.section_count, 0) AS section_count,
                           COALESCE(z.direct_teacher_count, 0) AS direct_teacher_count
                    FROM exam_schedules es LEFT JOIN faculties f ON f.id=es.organizing_faculty_id
                    LEFT JOIN (
                        SELECT exam_schedule_id, COUNT(DISTINCT course_section_id) AS section_count,
                               COUNT(DISTINCT direct_teacher_id_snapshot) AS direct_teacher_count
                        FROM exam_sessions WHERE exam_schedule_id IN (:ids)
                        GROUP BY exam_schedule_id
                    ) z ON z.exam_schedule_id=es.id
                    WHERE es.id IN (:ids)
                    """, Map.of("ids", chunk), (rs, n) -> new ScheduleScope(
                    rs.getLong("id"), rs.getInt("policy_version"), nullableLong(rs, "organizing_faculty_id"),
                    combine(rs.getString("faculty_code"), rs.getString("faculty_name")),
                    rs.getLong("section_count"), rs.getLong("direct_teacher_count")));
            rows.forEach(s -> result.put(s.scheduleId(), s));
        }
        return Map.copyOf(result);
    }

    @Transactional(readOnly = true)
    public Map<Long, SessionScope> sessionScopes(long scheduleId) {
        var rows = jdbc.query("""
                SELECT s.id, s.organizing_faculty_id_snapshot AS faculty_id,
                       f.code AS faculty_code, f.name AS faculty_name,
                       s.course_section_id, cs.course_class_code,
                       s.direct_teacher_id_snapshot AS teacher_id, i.teacher_code, i.full_name,
                       s.responsible_department_id_snapshot AS department_id, s.teaching_revision_snapshot AS revision
                FROM exam_sessions s
                LEFT JOIN faculties f ON f.id=s.organizing_faculty_id_snapshot
                LEFT JOIN course_sections cs ON cs.id=s.course_section_id
                LEFT JOIN invigilators i ON i.id=s.direct_teacher_id_snapshot
                WHERE s.exam_schedule_id=:id
                """, Map.of("id", scheduleId), (rs, n) -> new SessionScope(
                rs.getLong("id"), nullableLong(rs, "faculty_id"),
                combine(rs.getString("faculty_code"), rs.getString("faculty_name")),
                nullableLong(rs, "course_section_id"), rs.getString("course_class_code"),
                nullableLong(rs, "teacher_id"), rs.getString("teacher_code"), rs.getString("full_name"),
                nullableLong(rs, "department_id"), nullableLong(rs, "revision")));
        Map<Long, SessionScope> result = new HashMap<>();
        rows.forEach(s -> result.put(s.sessionId(), s));
        return Map.copyOf(result);
    }

    private static Long nullableLong(ResultSet rs, String key) throws SQLException {
        long id = rs.getLong(key);
        return rs.wasNull() ? null : id;
    }

    private static String combine(String first, String second) {
        if (first == null || first.isBlank()) return second;
        if (second == null || second.isBlank()) return first;
        return first + " · " + second;
    }

    private static String identity(Long id, String display) {
        if (id == null) return "Không lưu snapshot";
        if (display == null || display.isBlank()) return "#" + id + " (không tìm thấy tên trong danh mục)";
        return display + " [#" + id + "]";
    }
}
