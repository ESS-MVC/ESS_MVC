package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.section.SectionSnapshot;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;

import java.util.*;
import java.util.stream.Collectors;

/** Canonical term/section scope. Never infer a lecturer, course section or organizing faculty. */
public final class SectionDemandCompiler {
    private SectionDemandCompiler() {}

    public record Demand(SectionSnapshot section, Subject subject, List<Student> students,
                         Set<Long> sameSubjectTeachers) {
        public Demand {
            students = List.copyOf(students);
            sameSubjectTeachers = Set.copyOf(sameSubjectTeachers);
        }
    }
    private record Key(Long subject, String student) {}

    public static List<Demand> compile(String term, Long facultyId, List<Long> requested,
            List<Subject> subjects, List<Student> students, List<StudentEnrollment> enrollments,
            List<SectionSnapshot> snapshots) {
        if (term == null || term.isBlank() || !term.equals(term.strip()) || term.length() > 20
                || (facultyId != null && facultyId <= 0)) throw bad("Kỳ thi hoặc khoa tổ chức không hợp lệ.");
        Set<Long> selected = requested == null ? Set.of() : new HashSet<>(requested);
        Map<Long, Subject> byId = new HashMap<>();
        Map<String, Subject> byCode = new HashMap<>();
        for (Subject subject : subjects) {
            if (subject == null || subject.getId() == null) continue;
            if (byId.put(subject.getId(), subject) != null) throw bad("Danh mục môn thi trùng ID.");
            if (byCode.put(norm(subject.getSubjectCode()), subject) != null) throw bad("Danh mục môn thi trùng mã.");
        }
        if (selected.stream().anyMatch(id -> id == null || !byId.containsKey(id)))
            throw bad("Môn được chọn không có trong danh mục.");
        Map<String, Student> studentByCode = new HashMap<>();
        for (Student student : students) {
            if (student == null || student.getStudentCode() == null) continue;
            if (studentByCode.put(norm(student.getStudentCode()), student) != null)
                throw bad("Danh mục thí sinh trùng mã.");
        }

        Set<Key> eligible = new HashSet<>();
        for (StudentEnrollment enrollment : enrollments) {
            if (enrollment == null || !Boolean.TRUE.equals(enrollment.getIsEligible())
                    || enrollment.getSemesterId() == null) continue;
            if (!term.equalsIgnoreCase(enrollment.getSemesterId().strip())) continue;
            Subject subject = byCode.get(norm(enrollment.getSubjectCode()));
            if (subject == null) {
                if (selected.isEmpty()) throw bad("Đăng ký đủ điều kiện chứa mã môn không có trong danh mục.");
                continue;
            }
            if (!selected.isEmpty() && !selected.contains(subject.getId())) continue;
            if (!term.equals(enrollment.getSemesterId().strip())) throw bad("Mã kỳ học có alias chưa xác nhận.");
            var key = new Key(subject.getId(), norm(enrollment.getStudentCode()));
            if (!studentByCode.containsKey(key.student()) || !eligible.add(key))
                throw bad("Đăng ký thiếu sinh viên hoặc trùng sinh viên/môn/kỳ.");
        }

        Map<Key, SectionSnapshot> ownerByRegistration = new HashMap<>();
        Set<Long> sectionIds = new HashSet<>();
        Map<Long, Set<Long>> teachersBySubject = new HashMap<>();
        for (SectionSnapshot section : snapshots) {
            if (section == null || section.id() == null || !sectionIds.add(section.id())
                    || !term.equals(section.termCode())) throw bad("Danh sách lớp học phần thiếu hoặc trùng khóa kỳ.");
            Subject subject = byId.get(section.subjectId());
            if (subject == null) throw bad("Lớp học phần tham chiếu môn không tồn tại.");
            if (!selected.isEmpty() && !selected.contains(subject.getId())) continue;
            if (section.organizingFacultyId() == null || section.organizingFacultyId() <= 0
                    || section.courseClassCode() == null || section.courseClassCode().isBlank())
                throw bad("Lớp thiếu mã hoặc khoa tổ chức.");
            if (section.active()) teachersBySubject.computeIfAbsent(subject.getId(), id -> new HashSet<>())
                    .addAll(section.teacherIds());
            for (String studentCode : section.studentCodes()) {
                var key = new Key(subject.getId(), norm(studentCode));
                if (!eligible.contains(key) || ownerByRegistration.put(key, section) != null)
                    throw bad("Roster lớp không khớp đăng ký đủ điều kiện hoặc trùng sinh viên giữa 2 lớp.");
            }
        }
        // A missing owner cannot be silently excluded from a faculty scope.
        for (Key key : eligible) {
            SectionSnapshot section = ownerByRegistration.get(key);
            if (section == null) throw bad("Sinh viên/môn/kỳ đủ điều kiện chưa liên kết lớp học phần.");
            if (!section.active()) throw bad("Sinh viên thuộc lớp học phần đã ngừng hoạt động.");
        }
        List<Demand> result = new ArrayList<>();
        for (SectionSnapshot section : snapshots) {
            if (!section.active() || section.studentCodes().isEmpty()
                    || (!selected.isEmpty() && !selected.contains(section.subjectId()))
                    || (facultyId != null && !facultyId.equals(section.organizingFacultyId()))) continue;
            Subject subject = byId.get(section.subjectId());
            if (!com.ess.common.util.ExamDurationPolicy.allowed(subject.getDefaultDuration()))
                throw bad("[HC-09] " + subject.getSubjectCode() + ": " + com.ess.common.util.ExamDurationPolicy.ERROR);
            if (SubjectPolicy.isPracticalOrOral(subject) && section.teacherIds().isEmpty())
                throw bad("Lớp TH/VĐ " + section.courseClassCode() + " thiếu giảng viên trực tiếp dạy.");
            List<Student> roster = section.studentCodes().stream().map(SectionDemandCompiler::norm)
                    .sorted().map(studentByCode::get).toList();
            result.add(new Demand(section, subject, roster,
                    teachersBySubject.getOrDefault(subject.getId(), Set.of())));
        }
        if (result.isEmpty()) throw bad("Phạm vi đã chọn không có lớp đăng ký đủ điều kiện.");
        Set<Long> demandedSubjects = result.stream().map(d -> d.subject().getId()).collect(Collectors.toSet());
        if (!demandedSubjects.containsAll(selected)) throw bad("Môn được chọn không có roster đủ điều kiện trong khoa.");
        return result.stream().sorted(Comparator.comparing(d -> d.section().id())).toList();
    }

    static String norm(String value) {
        if (value == null || value.isBlank()) throw bad("Thiếu mã định danh nghiệp vụ.");
        return value.strip().toUpperCase(Locale.ROOT);
    }

    static BusinessException bad(String message) {
        return new BusinessException(409, message);
    }
}
