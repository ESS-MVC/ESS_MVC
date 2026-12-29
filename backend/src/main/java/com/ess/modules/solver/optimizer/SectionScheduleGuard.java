package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.section.SectionSnapshot;
import java.util.*;

/** Mandatory V2 provenance and roster checks; existing all-nine validator still runs separately. */
public final class SectionScheduleGuard {
    private SectionScheduleGuard() {}
    private record Assignment(Long subject, String student, Long faculty, Long section) {}

    public static boolean isSectionPolicy(ExamSchedule schedule) {
        return schedule != null && (schedule.getPolicyVersion() == ExamStaffingPolicy.CAMPUS_ONE_MCQ_POLICY
                || schedule.getPolicyVersion() == ExamStaffingPolicy.CAMPUS_TWO_MCQ_POLICY);
    }

    /** Unknown versions cannot be treated as legacy defaults during mutation or validation. */
    public static void requireSupportedPolicy(ExamSchedule schedule) {
        if (schedule != null) ExamStaffingPolicy.mcqProctorsForSchedule(schedule);
    }

    /** Historical schedules remain readable; new writes require a supported Campus provenance. */
    public static void requireCampusWrite(ExamSchedule schedule) {
        requireSupportedPolicy(schedule);
        if (!isSectionPolicy(schedule)) {
            throw SectionDemandCompiler.bad("Phương án lịch cũ thiếu dữ liệu lớp học phần. Hãy sinh lại theo chính sách Campus trước khi chỉnh hoặc công bố.");
        }
    }

    /** Returns a valid direct anchor for a prospective team; no automatic mutation here. */
    public static Long requireTeachingTeam(ExamSession session, SectionSnapshot current, List<Invigilator> prospective) {
        requireSupportedPolicy(session.getExamSchedule());
        if (!isSectionPolicy(session.getExamSchedule())) return null;
        if (!SubjectPolicy.isPracticalOrOral(session.getSubject())) {
            if (session.getCourseSectionId()!=null && current==null)
                throw SectionDemandCompiler.bad("Thông tin lớp học phần của ca thi không còn hợp lệ.");
            return null;
        }
        if (current == null || !current.active() || !Objects.equals(session.getCourseSectionId(), current.id())
                || !Objects.equals(session.getSubject().getId(), current.subjectId())
                || !Objects.equals(session.getExamSchedule().getAcademicTerm(),current.termCode())
                || !Objects.equals(session.getOrganizingFacultyIdSnapshot(),current.organizingFacultyId())
                || !Objects.equals(session.getTeachingRevisionSnapshot(),current.teachingRevision()))
            throw SectionDemandCompiler.bad("Phân công giảng dạy của lớp đã thay đổi hoặc không đầy đủ. Cần tạo lại phương án.");
        Long department = session.getSubject().getResponsibleDepartmentId();
        if (department == null || department<=0 || !department.equals(session.getResponsibleDepartmentIdSnapshot()))
            throw SectionDemandCompiler.bad("Bộ môn phụ trách của môn thi đã thay đổi hoặc chưa xác định.");
        if (prospective == null || prospective.size()!=2)
            throw SectionDemandCompiler.bad("TH/VĐ phải có đúng hai giám thị.");
        Set<Long> matching = new TreeSet<>();
        Set<Long> seen = new HashSet<>();
        for (Invigilator educator:prospective) {
            if (educator==null || educator.getId()==null || !seen.add(educator.getId())
                    || !educator.isActive() || !department.equals(educator.getDepartmentId()))
                throw SectionDemandCompiler.bad("Hai giám thị TH/VĐ phải là hai người hoạt động thuộc đúng bộ môn.");
            if (current.teacherIds().contains(educator.getId())) matching.add(educator.getId());
        }
        if (!SubjectPolicy.matchesPairFaculty(session.getSubject(), prospective.get(0), prospective.get(1)))
            throw SectionDemandCompiler.bad("Giám thị không đáp ứng khoa phụ trách.");
        if (matching.isEmpty()) throw SectionDemandCompiler.bad("Không có giảng viên trực tiếp dạy lớp học phần trong ca thi.");
        return session.getDirectTeacherIdSnapshot()!=null && matching.contains(session.getDirectTeacherIdSnapshot()) ? session.getDirectTeacherIdSnapshot() : matching.iterator().next();
    }

    public static void requireComplete(ExamSchedule schedule, List<SectionDemandCompiler.Demand> demands,
            List<ExamSession> sessions) {
        requireSupportedPolicy(schedule);
        if (!isSectionPolicy(schedule)) return;
        Set<Assignment> expected = new HashSet<>(), actual = new HashSet<>();
        Map<Long,SectionSnapshot> byId = new HashMap<>();
        for (var demand:demands) {
            byId.put(demand.section().id(),demand.section());
            Long section = SubjectPolicy.isPracticalOrOral(demand.subject())?demand.section().id():null;
            for (var student:demand.students()) {
                if (!expected.add(new Assignment(demand.subject().getId(),SectionDemandCompiler.norm(student.getStudentCode()),
                        demand.section().organizingFacultyId(),section)))
                    throw SectionDemandCompiler.bad("Roster phạm vi bị trùng thí sinh.");
            }
        }
        for (var session:sessions) {
            if (session==null || session.getSubject()==null || session.getOrganizingFacultyIdSnapshot()==null)
                throw SectionDemandCompiler.bad("Thiếu snapshot phạm vi tổ chức.");
            if (schedule.getOrganizingFacultyId()!=null && !schedule.getOrganizingFacultyId().equals(session.getOrganizingFacultyIdSnapshot()))
                throw SectionDemandCompiler.bad("Ca thi không thuộc khoa của phương án.");
            if (SubjectPolicy.isPracticalOrOral(session.getSubject())) {
                Long direct = requireTeachingTeam(session,byId.get(session.getCourseSectionId()),session.getInvigilators());
                if (!Objects.equals(direct,session.getDirectTeacherIdSnapshot()))
                    throw SectionDemandCompiler.bad("Snapshot giảng viên trực tiếp không khớp với danh sách coi thi.");
            } else if (session.getCourseSectionId()!=null || session.getDirectTeacherIdSnapshot()!=null
                    || session.getResponsibleDepartmentIdSnapshot()!=null || session.getTeachingRevisionSnapshot()!=null) {
                throw SectionDemandCompiler.bad("Ca thi lý thuyết chứa dữ liệu lớp hoặc giảng viên không phù hợp.");
            }
            if (session.getRegistrations()==null || session.getRegistrations().isEmpty())
                throw SectionDemandCompiler.bad("Ca thi V2 không có thí sinh đủ điều kiện.");
            for (var reg:session.getRegistrations()) {
                var key=new Assignment(session.getSubject().getId(),SectionDemandCompiler.norm(reg.getMssv()),
                        session.getOrganizingFacultyIdSnapshot(),session.getCourseSectionId());
                if (!actual.add(key)) throw SectionDemandCompiler.bad("Trùng phân công thí sinh trong phạm vi.");
            }
        }
        if (!actual.equals(expected))
            throw SectionDemandCompiler.bad("Phương án thiếu hoặc dư thí sinh/môn/lớp/khoa so với đăng ký hiện tại.");
    }
}
