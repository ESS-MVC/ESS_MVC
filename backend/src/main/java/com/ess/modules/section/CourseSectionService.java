package com.ess.modules.section;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import java.sql.ResultSet;
import java.sql.SQLException;

@Service
public class CourseSectionService {
    private final JdbcTemplate db;

    private final ScheduleTimeBlockService gate;
    private final CourseSectionAudit audit;
    public CourseSectionService(JdbcTemplate db,ScheduleTimeBlockService gate,CourseSectionAudit audit) {
        this.db=db;this.gate=gate;this.audit=audit;
    }
    private String target(Long id){return "CourseSection#"+id;}

    public record SectionKey(String termCode, String subjectCode, String facultyCode, String courseClassCode) {
        public SectionKey {
            termCode = required(termCode,20,"Mã kỳ");
            subjectCode = required(subjectCode,50,"Mã môn");
            facultyCode = required(facultyCode,20,"Mã khoa điều phối");
            courseClassCode = required(courseClassCode,50,"Mã lớp học phần");
        }
    }

    public record SectionRow(Long id, String termCode, Long subjectId, String subjectCode, String facultyCode,
            String courseClassCode, Long organizingFacultyId, long teachingRevision, boolean active) {}
    public record TeacherRow(Long id, String teacherCode, String fullName, boolean active) {}
    public record RosterRow(Long enrollmentId, String studentCode, boolean eligible) {}
    public record StudentClassification(String studentCode, String programCode, String trackCode) {}

    private static final String BASE = """
        SELECT c.id,c.term_code,c.subject_id,s.subject_code,f.code,c.course_class_code,
               c.organizing_faculty_id,c.teaching_revision,c.active
        FROM course_sections c JOIN subjects s ON c.subject_id=s.id JOIN faculties f ON c.organizing_faculty_id=f.id
        """;
    private static SectionRow row(ResultSet r, int n) throws SQLException {
        return new SectionRow(r.getLong("id"), r.getString("term_code"),r.getLong("subject_id"),
                r.getString("subject_code"),r.getString("code"),r.getString("course_class_code"),
                r.getLong("organizing_faculty_id"),r.getLong("teaching_revision"),r.getBoolean("active"));
    }

    public static String required(String value, int max, String label) {
        if (value == null || value.isBlank() || value.strip().length()>max
                || value.strip().chars().anyMatch(Character::isISOControl))
            throw new BusinessException(label+" không hợp lệ.");
        return value.strip();
    }
    private static String optional(String value, int max, String label) {
        return value==null || value.isBlank() ? null : required(value,max,label);
    }

    @Transactional(readOnly=true)
    public List<SectionRow> list(String termCode) {
        if (termCode == null || termCode.isBlank()) return db.query(BASE+" ORDER BY c.term_code,c.id",CourseSectionService::row);
        return db.query(BASE+" WHERE BINARY c.term_code=BINARY ? ORDER BY c.id",CourseSectionService::row,
                required(termCode,20,"Mã kỳ"));
    }

    @Transactional(readOnly=true)
    public SectionRow details(Long id) { return getRow(id,false); }

    @Transactional(readOnly=true)
    public Optional<SectionRow> find(SectionKey key) { return findKey(key,false); }

    private Optional<SectionRow> findKey(SectionKey key, boolean lock) {
        return db.query(BASE+"""
            WHERE BINARY c.term_code=BINARY ? AND BINARY s.subject_code=BINARY ? AND BINARY f.code=BINARY ?
            AND BINARY c.course_class_code=BINARY ?
            """+(lock?" FOR UPDATE":""),CourseSectionService::row,key.termCode(),key.subjectCode(),key.facultyCode(),
                key.courseClassCode()).stream().findFirst();
    }
    private SectionRow getRow(Long id, boolean lock) {
        return db.query(BASE+" WHERE c.id=?"+(lock?" FOR UPDATE":""),CourseSectionService::row,id).stream().findFirst()
                .orElseThrow(()->new ResourceNotFoundException("Không tìm thấy lớp học phần."));
    }

    /** Verifies exact catalog codes. No case-fold/alias/department inference. */
    @Transactional(readOnly=true)
    public void validateKey(SectionKey key) {
        subjectId(key.subjectCode(),false);
        facultyId(key.facultyCode(),false);
    }
    private Long subjectId(String code, boolean lock) {
        return exactId("SELECT id FROM subjects WHERE BINARY subject_code=BINARY ?"+(lock?" FOR UPDATE":""),code,"môn");
    }
    private Long facultyId(String code, boolean lock) {
        return exactId("SELECT id FROM faculties WHERE BINARY code=BINARY ?"+(lock?" FOR UPDATE":""),code,"khoa");
    }
    private Long teacherId(String code, boolean lock) {
        return exactId("SELECT id FROM invigilators WHERE BINARY teacher_code=BINARY ? AND is_active=TRUE"+
                (lock?" FOR UPDATE":""),required(code,50,"Mã giảng viên"),"giảng viên đang hoạt động");
    }
    private Long exactId(String sql,String code,String label) {
        List<Long> matches=db.queryForList(sql,Long.class,code);
        if(matches.size()!=1)throw new BusinessException("Mã "+label+" không tồn tại hoặc không duy nhất: "+code);
        return matches.getFirst();
    }

    @Transactional
    public Long create(SectionKey key) {
        gate.lockForMutation();
        Long subject=subjectId(key.subjectCode(),true);
        Long faculty=facultyId(key.facultyCode(),true);
        if(findKey(key,true).isPresent())throw new BusinessException(409,"Lớp học phần đã tồn tại.");
        db.update("""
            INSERT INTO course_sections(term_code,subject_id,organizing_faculty_id,course_class_code)
            VALUES (?,?,?,?)
            """,key.termCode(),subject,faculty,key.courseClassCode());
        SectionRow created=findKey(key,true).orElseThrow();
        audit.record("SECTION_CREATE",target(created.id()),null,created);
        return created.id();
    }

    @Transactional
    public void setActive(Long id,boolean active) {
        gate.lockForMutation();
        SectionRow row=getRow(id,true);
        if(row.active()==active)return;
        db.update("UPDATE course_sections SET active=?,teaching_revision=teaching_revision+1 WHERE id=?",active,id);
        audit.record("SECTION_ACTIVE",target(id),row.active(),active);
    }
    @Transactional(readOnly=true)
    public List<TeacherRow> teachers(Long id) {
        getRow(id,false);
        return db.query("""
            SELECT i.id,i.teacher_code,i.full_name,i.is_active FROM course_teaching_assignments a
            JOIN invigilators i ON a.invigilator_id=i.id WHERE a.section_id=? ORDER BY i.teacher_code
            """,(r,n)->new TeacherRow(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4)),id);
    }
    @Transactional(readOnly=true)
    public List<RosterRow> roster(Long id) {
        getRow(id,false);
        return db.query("SELECT id,student_code,is_eligible FROM student_enrollments WHERE course_section_id=? ORDER BY student_code",
                (r,n)->new RosterRow(r.getLong(1),r.getString(2),r.getBoolean(3)),id);
    }
    @Transactional(readOnly=true)
    public void validateTeacher(String code) { teacherId(code,false); }
    @Transactional
    public void assignTeacher(Long id,String code) {
        gate.lockForMutation();
        requireActive(getRow(id,true));
        Long teacher=teacherId(code,true);
        if(Objects.equals(1,db.queryForObject(
                "SELECT COUNT(*) FROM course_teaching_assignments WHERE section_id=? AND invigilator_id=?",
                Integer.class,id,teacher))) return;
        db.update("INSERT INTO course_teaching_assignments(section_id,invigilator_id) VALUES (?,?)",id,teacher);
        bump(id);
        audit.record("SECTION_TEACHER_ADD",target(id),null,Map.of("teacherId",teacher));
    }
    @Transactional
    public void removeTeacher(Long id,Long teacherId) {
        gate.lockForMutation();
        getRow(id,true);
        if(db.update("DELETE FROM course_teaching_assignments WHERE section_id=? AND invigilator_id=?",id,teacherId)>0){
            bump(id);
            audit.record("SECTION_TEACHER_REMOVE",target(id),Map.of("teacherId",teacherId),null);
        }
    }

    private record Enrollment(Long id,Long sectionId,String term,String subject,String classCode) {}
    private Enrollment enrollment(SectionKey key,String studentCode,boolean lock) {
        String student=required(studentCode,20,"Mã sinh viên");
        List<Enrollment> rows=db.query("""
            SELECT id,course_section_id,semester_id,subject_code,course_class_code
            FROM student_enrollments WHERE BINARY student_code=BINARY ? AND BINARY semester_id=BINARY ?
              AND BINARY subject_code=BINARY ?
            """+(lock?" FOR UPDATE":""),(r,n)->new Enrollment(r.getLong("id"),
                r.getObject("course_section_id",Long.class),r.getString("semester_id"),r.getString("subject_code"),
                r.getString("course_class_code")),student,key.termCode(),key.subjectCode());
        if(rows.size()!=1 || !key.courseClassCode().equals(rows.getFirst().classCode()))
            throw new BusinessException("Không có đăng ký đúng môn, kỳ và mã lớp học phần đã xác minh.");
        return rows.getFirst();
    }
    @Transactional(readOnly=true)
    public void validateLink(SectionKey key,String studentCode) {
        Enrollment e=enrollment(key,studentCode,false);
        Optional<SectionRow> row=findKey(key,false);
        if(e.sectionId()!=null && (row.isEmpty() || !e.sectionId().equals(row.get().id())))
            throw new BusinessException(409,"Đăng ký đã liên kết với lớp/khoa khác.");
    }
    @Transactional
    public void linkEnrollment(Long id,String studentCode) {
        gate.lockForMutation();
        SectionRow row=requireActive(getRow(id,true));
        Enrollment e=enrollment(new SectionKey(row.termCode(),row.subjectCode(),row.facultyCode(),row.courseClassCode()),studentCode,true);
        if(e.sectionId()!=null) {
            if(e.sectionId().equals(id))return;
            throw new BusinessException(409,"Đăng ký đã liên kết với lớp/khoa khác.");
        }
        if(db.update("UPDATE student_enrollments SET course_section_id=? WHERE id=? AND course_section_id IS NULL",id,e.id())!=1)
            throw new BusinessException(409,"Đăng ký đã thay đổi.");
        bump(id);
        audit.record("SECTION_ROSTER_LINK",target(id),null,Map.of("enrollmentId",e.id()));
    }
    @Transactional
    public void unlinkEnrollment(Long id,Long enrollmentId) {
        gate.lockForMutation();
        getRow(id,true);
        if(db.update("UPDATE student_enrollments SET course_section_id=NULL WHERE id=? AND course_section_id=?",
                enrollmentId,id)>0){
            bump(id);
            audit.record("SECTION_ROSTER_UNLINK",target(id),Map.of("enrollmentId",enrollmentId),null);
        }
    }
    private void bump(Long id) { db.update("UPDATE course_sections SET teaching_revision=teaching_revision+1 WHERE id=?",id); }
    private SectionRow requireActive(SectionRow row) {
        if(!row.active())throw new BusinessException("Lớp học phần đang ngừng hoạt động.");
        return row;
    }

    @Transactional(readOnly=true)
    public StudentClassification classification(String code) {
        String student=required(code,20,"Mã SV");
        return db.query("SELECT student_code,program_code,track_code FROM students WHERE BINARY student_code=BINARY ?",
                (r,n)->new StudentClassification(r.getString(1),r.getString(2),r.getString(3)),student)
                .stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Không tìm thấy sinh viên."));
    }
    @Transactional
    public void updateClassification(String code,String program,String track) {
        gate.lockForMutation();
        String student=required(code,20,"Mã SV");
        String p=optional(program,30,"Mã ngành"), t=optional(track,30,"Mã hướng");
        if(p==null&&t!=null)throw new BusinessException("Cần mã ngành cho mã hướng.");
        exactId("SELECT id FROM students WHERE BINARY student_code=BINARY ? FOR UPDATE",student,"sinh viên");
        StudentClassification before=classification(student);
        var after=new StudentClassification(student,p,t);
        if(before.equals(after))return;
        db.update("UPDATE students SET program_code=?,track_code=? WHERE BINARY student_code=BINARY ?",p,t,student);
        audit.record("STUDENT_CLASSIFICATION","Student#"+student,before,after);
    }

    @Transactional(readOnly=true)
    public SectionSnapshot snapshot(Long id) { return snapshot(getRow(id,false),false); }

    /** Lock exact row + relevant active teacher and roster rows in caller transaction. */
    @Transactional(propagation=Propagation.MANDATORY)
    public SectionSnapshot lockSnapshot(Long id) { return snapshot(getRow(id,true),true); }

    @Transactional(readOnly=true, noRollbackFor=com.ess.common.exception.BusinessException.class)
    public List<SectionSnapshot> listForTerm(String term) {
        String canonical=required(term,20,"Mã kỳ");
        List<SectionRow> rows=db.query(BASE+" WHERE BINARY c.term_code=BINARY ? ORDER BY c.id",CourseSectionService::row,canonical);
        Map<Long,Set<Long>> teachers=new HashMap<>();
        db.query("""
            SELECT a.section_id,a.invigilator_id FROM course_teaching_assignments a JOIN course_sections c ON c.id=a.section_id
            JOIN invigilators i ON i.id=a.invigilator_id WHERE BINARY c.term_code=BINARY ? AND i.is_active=TRUE
            """,r->{teachers.computeIfAbsent(r.getLong(1),k->new LinkedHashSet<>()).add(r.getLong(2));},canonical);
        Map<Long,SectionRow> byId=new HashMap<>();
        for(SectionRow row:rows)byId.put(row.id(),row);
        Map<Long,Set<String>> roster=new HashMap<>();
        db.query("""
            SELECT e.course_section_id,e.student_code,e.semester_id,e.subject_code,e.course_class_code,e.is_eligible
            FROM student_enrollments e JOIN course_sections c ON c.id=e.course_section_id WHERE BINARY c.term_code=BINARY ?
            """, r->{
                SectionRow section=byId.get(r.getLong(1));
                verifyRoster(section,r.getString(3),r.getString(4),r.getString(5));
                if(r.getBoolean(6)) roster.computeIfAbsent(section.id(),k->new LinkedHashSet<>()).add(r.getString(2));
            },canonical);
        return rows.stream().map(r->toSnapshot(r,teachers.getOrDefault(r.id(),Set.of()),
                roster.getOrDefault(r.id(),Set.of()))).toList();
    }
    private SectionSnapshot snapshot(SectionRow row,boolean lock) {
        Set<Long> teachers=new LinkedHashSet<>(db.queryForList("""
            SELECT a.invigilator_id FROM course_teaching_assignments a JOIN invigilators i ON a.invigilator_id=i.id
            WHERE a.section_id=? AND i.is_active=TRUE
            """+(lock?" FOR UPDATE":""),Long.class,row.id()));
        Set<String> students=new LinkedHashSet<>();
        db.query("""
            SELECT student_code,semester_id,subject_code,course_class_code,is_eligible FROM student_enrollments
            WHERE course_section_id=?
            """+(lock?" FOR UPDATE":""),r->{
                verifyRoster(row,r.getString(2),r.getString(3),r.getString(4));
                if(r.getBoolean(5))students.add(r.getString(1));
            },row.id());
        return toSnapshot(row,teachers,students);
    }
    static void verifyRoster(SectionRow row,String term,String subject,String courseClass) {
        if(row==null || !Objects.equals(row.termCode(),term) || !Objects.equals(row.subjectCode(),subject)
                || !Objects.equals(row.courseClassCode(),courseClass))
            throw new BusinessException(409,"Liên kết lớp học phần không còn khớp dữ liệu đăng ký. Cần sửa dữ liệu.");
    }
    private static SectionSnapshot toSnapshot(SectionRow row,Set<Long> teachers,Set<String> roster) {
        return new SectionSnapshot(row.id(),row.termCode(),row.subjectId(),row.courseClassCode(),
                row.organizingFacultyId(),row.teachingRevision(),row.active(),teachers,roster);
    }
}
