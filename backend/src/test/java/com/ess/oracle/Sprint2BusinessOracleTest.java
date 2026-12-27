package com.ess.oracle;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.DemoHc07DepartmentCatalog;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.entity.SolverJob;
import com.ess.modules.solver.optimizer.ScheduleOptimizationService;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.StudentPortalService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Business-Oracle Tests for PR #42 (Sprint 2: ESS-33, ESS-34, ESS-42, ESS-61).
 * Every test asserts real business data output against leader review findings.
 * Expected on unfixed production code: tests reproducing real bugs MUST FAIL.
 */
@SpringBootTest
class Sprint2BusinessOracleTest {

    @Autowired private ScheduleOptimizationService optimizationService;
    @Autowired private ExamScheduleRepository examScheduleRepository;
    @Autowired private ExamSessionRepository examSessionRepository;
    @Autowired private SolverJobRepository solverJobRepository;
    @Autowired private SubjectRepository subjectRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private HardConstraintValidator hardConstraintValidator;
    @Autowired private ConstraintConfigService constraintConfigService;
    @Autowired private StudentRepository studentRepository;
    @Autowired private StudentEnrollmentRepository studentEnrollmentRepository;
    @Autowired private StudentPortalService studentPortalService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<String> createdTerms = new ArrayList<>();
    private final List<Long> createdSubjects = new ArrayList<>();

    private Subject writtenSubject(String examFormat) {
        String code = "O42-" + UUID.randomUUID().toString().substring(0, 12);
        Subject subject = subjectRepository.save(Subject.builder().subjectCode(code)
                .subjectName("Synthetic written oracle fixture").isGeneral("MULTIPLE_CHOICE".equals(examFormat))
                .examFormat(examFormat).build());
        createdSubjects.add(subject.getId());
        return subject;
    }

    private String uniqueTerm(String tag) {
        String term = "ORACLE_" + tag + "_" + (System.currentTimeMillis() % 100000);
        createdTerms.add(term);
        return term;
    }

    @AfterEach
    void cleanupOracleData() {
        for (String term : createdTerms) {
            List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                    .filter(s -> term.equals(s.getAcademicTerm()))
                    .toList();
            for (ExamSchedule s : schedules) {
                List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(s.getId());
                examSessionRepository.deleteAll(sessions);
                examScheduleRepository.delete(s);
            }
            jdbcTemplate.update("DELETE FROM solver_jobs WHERE academic_term = ?", term);
        }
        createdTerms.clear();
        subjectRepository.deleteAllById(createdSubjects);
        createdSubjects.clear();
    }

    private AlgorithmResultDTO waitForJob(String jobId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            AlgorithmResultDTO status = optimizationService.getJobStatus(jobId);
            if (!"PROCESSING".equalsIgnoreCase(status.getStatus())) {
                return status;
            }
            Thread.sleep(100);
        }
        return optimizationService.getJobStatus(jobId);
    }

    @Test
    @DisplayName("OR-42-01 [P0]: Solver must strictly respect strict subjectIds scope")
    void OR_42_01_solverIgnoresSubjectIds() throws Exception {
        String term = uniqueTerm("S1");
        Subject requested = writtenSubject("MULTIPLE_CHOICE");
        writtenSubject("MULTIPLE_CHOICE"); // Unrequested eligible decoy.
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .subjectIds(List.of(requested.getId()))
                .availableRoomIds(List.of(1L))
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        String jobId = optimizationService.queueAutoScheduling(req);
        waitForJob(jobId);

        List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                .filter(s -> term.equals(s.getAcademicTerm())).toList();
        assertFalse(schedules.isEmpty(), "Solver phải tạo ít nhất 1 ExamSchedule");
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(schedules.get(0).getId());
        assertFalse(sessions.isEmpty());
        long wrongSubjects = sessions.stream()
                .filter(s -> s.getSubject() == null || !Objects.equals(s.getSubject().getId(), requested.getId()))
                .count();
        assertEquals(0, wrongSubjects,
                "OR-42-01: Yêu cầu subjectIds scope nhưng solver đã xếp " + wrongSubjects + " ca thuộc môn khác!");
    }

    @Test
    @DisplayName("OR-42-02 [P0]: Solver must strictly respect req.availableRoomIds=[1]")
    void OR_42_02_solverIgnoresAvailableRoomIds() throws Exception {
        String term = uniqueTerm("R1");
        Subject requested = writtenSubject("MULTIPLE_CHOICE");
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .subjectIds(List.of(requested.getId()))
                .availableRoomIds(List.of(1L))
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        String jobId = optimizationService.queueAutoScheduling(req);
        waitForJob(jobId);

        List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                .filter(s -> term.equals(s.getAcademicTerm())).toList();
        assertFalse(schedules.isEmpty(), "Solver phải tạo ít nhất 1 ExamSchedule");
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(schedules.get(0).getId());
        assertFalse(sessions.isEmpty());
        long wrongRooms = sessions.stream()
                .filter(s -> s.getRoom() == null || !Objects.equals(s.getRoom().getId(), 1L))
                .count();
        assertEquals(0, wrongRooms,
                "OR-42-02: Yêu cầu availableRoomIds=[1] nhưng solver đã xếp " + wrongRooms + " ca vào phòng khác!");
    }

    @Test
    @DisplayName("OR-42-03 [P0]: Partial scheduling (unplaced subjects) must NOT report COMPLETED")
    void OR_42_03_partialSchedulingReportsCompleted() throws Exception {
        String term = uniqueTerm("PART");
        // Five valid independent subjects, one room and only one day (four slots).
        List<Long> requested = java.util.stream.IntStream.range(0, 5)
                .mapToObj(ignored -> writtenSubject("MULTIPLE_CHOICE").getId()).toList();
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 20))
                .subjectIds(requested).availableRoomIds(List.of(1L))
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        String jobId = optimizationService.queueAutoScheduling(req);
        AlgorithmResultDTO result = waitForJob(jobId);

        // Exactly one unplaced course; an early rejection for a malformed fixture is not a pass.
        assertEquals("INFEASIBLE", result.getStatus());
        assertEquals(1, result.getHardViolations());
        long totalSubjects = requested.size();
        List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                .filter(s -> term.equals(s.getAcademicTerm())).toList();
        long placedSubjects = schedules.isEmpty() ? 0 : examSessionRepository.findByExamScheduleId(schedules.get(0).getId())
                .stream().map(s -> s.getSubject().getId()).distinct().count();

        if (placedSubjects < totalSubjects) {
            assertNotEquals("COMPLETED", result.getStatus(),
                    "OR-42-03: Chỉ xếp được " + placedSubjects + "/" + totalSubjects + " môn nhưng job vẫn báo COMPLETED!");
        } else {
            fail("OR-42-03 precondition: tất cả môn đều đã xếp được (" + placedSubjects + "/" + totalSubjects + ")");
        }
    }

    @Test
    @DisplayName("OR-42-04 [P0]: Exact MSSV per subject & term (eligible only, no cross-term/cross-subject leakage)")
    void OR_42_04_generatedSessionsMissingStudentRegistrations() throws Exception {
        String term = uniqueTerm("STU");
        String oldTerm = "OLD_" + term;
        Subject s1 = writtenSubject("MULTIPLE_CHOICE");
        Subject s2 = writtenSubject("MULTIPLE_CHOICE");

        String suffix = String.valueOf(System.currentTimeMillis() % 100000);
        String okCode = "OROK" + suffix;
        String noEligCode = "ORNO" + suffix;
        String oldTermCode = "OROL" + suffix;

        Student stOk = studentRepository.save(Student.builder().studentCode(okCode).fullName("SV Hop Le").className("K46").faculty("CNTT").build());
        Student stNo = studentRepository.save(Student.builder().studentCode(noEligCode).fullName("SV Khong Du DK").className("K46").faculty("CNTT").build());
        Student stOld = studentRepository.save(Student.builder().studentCode(oldTermCode).fullName("SV Ky Truoc").className("K46").faculty("CNTT").build());

        StudentEnrollment enOk = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(stOk).studentCode(okCode).subjectCode(s1.getSubjectCode()).courseClassCode("LHP1")
                .semesterId(term).isEligible(true).build());
        StudentEnrollment enNo = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(stNo).studentCode(noEligCode).subjectCode(s1.getSubjectCode()).courseClassCode("LHP1")
                .semesterId(term).isEligible(false).build());
        StudentEnrollment enOld = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(stOld).studentCode(oldTermCode).subjectCode(s1.getSubjectCode()).courseClassCode("LHP1")
                .semesterId(oldTerm).isEligible(true).build());

        try {
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(LocalDate.of(2026, 12, 20))
                    .endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId(), s2.getId()))
                    .populationSize(10).maxGenerations(10).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            AlgorithmResultDTO result = waitForJob(jobId);
            assertEquals("COMPLETED", result.getStatus());

            List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                    .filter(s -> term.equals(s.getAcademicTerm())).toList();
            assertFalse(schedules.isEmpty());
            Long schedId = schedules.get(0).getId();

            List<String> s1Mssvs = jdbcTemplate.queryForList(
                    "SELECT sr.mssv FROM student_registrations sr JOIN exam_sessions es ON sr.exam_session_id = es.id "
                            + "WHERE es.exam_schedule_id = ? AND es.subject_id = ?",
                    String.class, schedId, s1.getId());
            List<String> s2Mssvs = jdbcTemplate.queryForList(
                    "SELECT sr.mssv FROM student_registrations sr JOIN exam_sessions es ON sr.exam_session_id = es.id "
                            + "WHERE es.exam_schedule_id = ? AND es.subject_id = ?",
                    String.class, schedId, s2.getId());

            assertEquals(List.of(okCode), s1Mssvs,
                    "Môn 1 chỉ được nhận đúng 1 SV hợp lệ của học kỳ hiện tại (loại SV is_eligible=false và SV kỳ trước)!");
            assertTrue(s2Mssvs.isEmpty(),
                    "Môn 2 chưa có đăng ký trong học kỳ này nên phải có 0 SV (không được lấy từ danh sách chung hay môn khác)!");
        } finally {
            studentEnrollmentRepository.deleteAllById(List.of(enOk.getId(), enNo.getId(), enOld.getId()));
            studentRepository.deleteAllById(List.of(stOk.getId(), stNo.getId(), stOld.getId()));
        }
    }

    @Test
    @DisplayName("OR-42-05 [P1]: 51-char academicTerm must not permanently lock term in activeTerms")
    void OR_42_05_academicTerm51CharsStucksTermLock() {
        String term51 = "ORACLE_LONG_TERM_" + "X".repeat(34); // length = 51 > VARCHAR(50)
        assertEquals(51, term51.length());
        createdTerms.add(term51);
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term51)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        try {
            optimizationService.queueAutoScheduling(req);
        } catch (Exception ignored) {
            // Expected DB failure or 400 validation
        }
        assertFalse(optimizationService.isTermLocked(term51),
                "OR-42-05: Mã học kỳ 51 ký tự làm lưu solver_jobs thất bại nhưng activeTerms vẫn bị kẹt khóa vĩnh viễn!");
    }

    @Test
    @DisplayName("OR-42-06 [P1]: solutionCount=2 must create 2 DRAFT ExamSchedule options")
    void OR_42_06_solutionCountTwoCreatesTwoDraftSchedules() throws Exception {
        String term = uniqueTerm("SOL2");
        List<Long> requested = List.of(writtenSubject("MULTIPLE_CHOICE").getId(),
                writtenSubject("MULTIPLE_CHOICE").getId());
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .subjectIds(requested)
                .populationSize(20).maxGenerations(20).solutionCount(2)
                .build();

        String jobId = optimizationService.queueAutoScheduling(req);
        waitForJob(jobId);

        long count = examScheduleRepository.findAll().stream()
                .filter(s -> term.equals(s.getAcademicTerm()) && "DRAFT".equals(s.getStatus()))
                .count();
        assertEquals(2, count,
                "OR-42-06: Yêu cầu solutionCount=2 nhưng chỉ tạo được " + count + " phương án DRAFT ExamSchedule!");
    }

    @Test
    @DisplayName("OR-42-07 [P1]: Hard constraints HC-01..HC-09 are inviolable and cannot be disabled via API")
    void OR_42_07_disablingHardConstraintIgnoredByValidator() {
        assertThrows(com.ess.common.exception.BusinessException.class, () ->
                constraintConfigService.saveHardConstraints(List.of(
                        ConstraintDTO.builder().constraintCode("HC-03").description("Sức chứa phòng")
                                .isHard(true).penaltyWeight(100).isEnabled(false).build()
                )));

        Room smallRoom = Room.builder().id(99L).roomCode("SMALL").capacity(1).build();
        Subject subj = Subject.builder().id(99L).subjectCode("TEST").subjectName("Test").build();
        com.ess.modules.student.entity.StudentRegistration r1 = new com.ess.modules.student.entity.StudentRegistration();
        r1.setMssv("SV1");
        com.ess.modules.student.entity.StudentRegistration r2 = new com.ess.modules.student.entity.StudentRegistration();
        r2.setMssv("SV2");
        ExamSession s = ExamSession.builder().id(99L).examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1).room(smallRoom).subject(subj).registrations(List.of(r1, r2)).invigilators(List.of()).build();

        List<Conflict> conflicts = hardConstraintValidator.validateAll9HardConstraints(List.of(s), List.of(), false);
        boolean hasCapacityConflict = conflicts.stream().anyMatch(c -> c.getConflictType().contains("CAPACITY"));
        assertTrue(hasCapacityConflict,
                "OR-42-07: HardConstraintValidator phải luôn thực thi HC-03 (CAPACITY)!");
    }

    @Test
    @DisplayName("OR-42-08 [P1]: Solver must exclude configured excluded dates and disabled slots")
    void OR_42_08_solverIgnoresExcludedDatesAndDisabledSlots() throws Exception {
        LocalDate excludedDate = LocalDate.of(2026, 12, 21);
        Long tempTfId = null;
        boolean insertedTempExcl = false;
        Integer excludedCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM exam_excluded_dates", Integer.class);
        if (excludedCount == null || excludedCount == 0) {
            Integer tfCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM exam_timeframe_configs", Integer.class);
            if (tfCount == null || tfCount == 0) {
                jdbcTemplate.update(
                        "INSERT INTO exam_timeframe_configs (start_date, end_date, required_slots) VALUES (?, ?, ?)",
                        LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 30), 4);
                tempTfId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM exam_timeframe_configs", Long.class);
                jdbcTemplate.update(
                        "INSERT INTO exam_slot_configs (timeframe_id, slot_number, label, start_time, duration_minutes, buffer_minutes, enabled) VALUES "
                                + "(?, 1, 'Ca 1', '07:30:00', 90, 15, 1), "
                                + "(?, 2, 'Ca 2', '09:30:00', 90, 15, 0), "
                                + "(?, 3, 'Ca 3', '13:30:00', 90, 15, 1)",
                        tempTfId, tempTfId, tempTfId);
                jdbcTemplate.update("INSERT INTO exam_excluded_dates (timeframe_id, excluded_date) VALUES (?, ?)", tempTfId, excludedDate);
            } else {
                Long tfId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM exam_timeframe_configs", Long.class);
                jdbcTemplate.update("INSERT INTO exam_excluded_dates (timeframe_id, excluded_date) VALUES (?, ?)", tfId, excludedDate);
                insertedTempExcl = true;
            }
        } else {
            excludedDate = jdbcTemplate.queryForObject("SELECT excluded_date FROM exam_excluded_dates LIMIT 1", LocalDate.class);
        }

        try {
            String term = uniqueTerm("EXCL");
            List<Long> requested = java.util.stream.IntStream.range(0, 3)
                    .mapToObj(ignored -> writtenSubject("MULTIPLE_CHOICE").getId()).toList();
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(excludedDate)
                    .endDate(excludedDate.plusDays(2))
                    .subjectIds(requested)
                    .populationSize(10).maxGenerations(10).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            waitForJob(jobId);

            List<ExamSchedule> schedules = examScheduleRepository.findAll().stream()
                    .filter(s -> term.equals(s.getAcademicTerm())).toList();
            assertFalse(schedules.isEmpty());
            final LocalDate targetExcluded = excludedDate;
            List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(schedules.get(0).getId());
            long onExcludedDate = sessions.stream()
                    .filter(s -> targetExcluded.equals(s.getExamDate()))
                    .count();
            assertEquals(0, onExcludedDate,
                    "OR-42-08: Ngày " + targetExcluded + " là ngày nghỉ trong exam_excluded_dates nhưng solver vẫn xếp " + onExcludedDate + " ca vào ngày này!");
            if (tempTfId != null) {
                long onDisabledSlot2 = sessions.stream().filter(s -> s.getTimeSlot() == 2).count();
                assertEquals(0, onDisabledSlot2,
                        "OR-42-08: Ca 2 đã bị tắt (enabled=0) nhưng solver vẫn xếp " + onDisabledSlot2 + " ca vào ca 2!");
            }
        } finally {
            if (tempTfId != null) {
                jdbcTemplate.update("DELETE FROM exam_excluded_dates WHERE timeframe_id = ?", tempTfId);
                jdbcTemplate.update("DELETE FROM exam_slot_configs WHERE timeframe_id = ?", tempTfId);
                jdbcTemplate.update("DELETE FROM exam_timeframe_configs WHERE id = ?", tempTfId);
            } else if (insertedTempExcl) {
                jdbcTemplate.update("DELETE FROM exam_excluded_dates WHERE excluded_date = ?", excludedDate);
            }
        }
    }

    @Test
    @DisplayName("OR-42-09 [P1]: HC-06 compares subject faculty, HC-07 compares the responsible department")
    void OR_42_09_hc06DoesNotCompareAgainstSubjectFaculty() {
        LocalDate day = LocalDate.of(2026, 12, 21);
        // Same faculty between the proctors is not enough: both are Economics (V23 id 3), the subject is IT.
        Invigilator inv1 = Invigilator.builder().id(1L).fullName("GV Kinh te 1").facultyId(3L).departmentId(30L).maxDutySlots(5).build();
        Invigilator inv2 = Invigilator.builder().id(2L).fullName("GV Kinh te 2").facultyId(3L).departmentId(31L).maxDutySlots(5).build();
        Subject csSubject = Subject.builder().id(1L).subjectCode("CS401").subjectName("Chuyên ngành CNTT")
                .faculty("Khoa Công nghệ thông tin").isGeneral(false).examFormat("ESSAY").build();
        Room standard = Room.builder().id(1L).roomCode("A101").capacity(40).roomType("STANDARD").build();

        ExamSession written = ExamSession.builder().id(1L).examDate(day).timeSlot(1)
                .room(standard).subject(csSubject).invigilators(List.of(inv1, inv2)).registrations(List.of()).build();

        List<Conflict> conflicts = hardConstraintValidator.validateAll9HardConstraints(List.of(written), List.of(), true);
        boolean hasHc06 = conflicts.stream().anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType()));
        assertTrue(hasHc06,
                "OR-42-09: Cả 2 GT đều thuộc Khoa Kinh tế nhưng coi môn chuyên ngành Khoa CNTT -> validator phải báo HC06_FACULTY_MISMATCH!");
        assertEquals(List.of("HC06_FACULTY_MISMATCH"), conflicts.stream().map(Conflict::getConflictType).toList());

        // Isolate HC-07: valid LAB, the correct faculty, and an explicit synthetic subject department.
        Subject practical = Subject.builder().id(2L).subjectCode("DEMO-OR42-09").subjectName("Synthetic practice")
                .faculty("Khoa Công nghệ thông tin").isGeneral(false).examFormat("PRACTICAL").build();
        Room lab = Room.builder().id(2L).roomCode("LAB01").capacity(40).roomType("LAB").build();
        Invigilator wrong1 = Invigilator.builder().id(3L).facultyId(1L).departmentId(88L).maxDutySlots(5).build();
        Invigilator wrong2 = Invigilator.builder().id(4L).facultyId(1L).departmentId(88L).maxDutySlots(5).build();
        Invigilator right1 = Invigilator.builder().id(5L).facultyId(1L).departmentId(77L).maxDutySlots(5).build();
        Invigilator right2 = Invigilator.builder().id(6L).facultyId(1L).departmentId(77L).maxDutySlots(5).build();
        ExamSession practicalSession = ExamSession.builder().id(2L).examDate(day).timeSlot(2).room(lab)
                .subject(practical).invigilators(List.of(wrong1, wrong2)).registrations(List.of()).build();

        var policy = new Hc07DepartmentPolicy();
        var practicalValidator = new HardConstraintValidator();
        practicalValidator.setConstraintConfigService(constraintConfigService);
        practicalValidator.setHc07DepartmentPolicy(policy);

        var unmapped = practicalValidator.validateAll9HardConstraints(List.of(practicalSession), List.of(), true);
        assertEquals(List.of("HC07_DEPARTMENT_UNRESOLVED"), unmapped.stream().map(Conflict::getConflictType).toList());
        assertTrue(unmapped.getFirst().getDescription().contains("V32"));

        practical.setResponsibleDepartmentId(77L);
        List<Conflict> pConflicts = practicalValidator.validateAll9HardConstraints(List.of(practicalSession), List.of(), true);
        assertTrue(pConflicts.stream().anyMatch(c -> "HC07_DEPARTMENT_MISMATCH".equals(c.getConflictType())),
                "OR-42-09b: Hai GT cùng khoa và cùng bộ môn 88, nhưng môn thi do bộ môn 77 phụ trách.");
        assertEquals(List.of("HC07_DEPARTMENT_MISMATCH"), pConflicts.stream().map(Conflict::getConflictType).toList());

        practicalSession.setInvigilators(List.of(right1, wrong2));
        assertEquals(List.of("HC07_DEPARTMENT_MISMATCH"), practicalValidator
                .validateAll9HardConstraints(List.of(practicalSession), List.of(), true)
                .stream().map(Conflict::getConflictType).toList());
        practicalSession.setInvigilators(List.of(right1, right2));
        assertTrue(practicalValidator.validateAll9HardConstraints(List.of(practicalSession), List.of(), true).isEmpty(),
                "OR-42-09c: Hai GT thuộc bộ môn phụ trách 77 phải hợp lệ với mọi cờ đang bật.");
    }

    @Test
    @DisplayName("OR-42-10 [P1]: Drag-drop must enforce 2 invigilators for a non-general essay exam (HC-04)")
    void OR_42_10_dragDropSkipsTwoInvigilatorsCheck() {
        Invigilator onlyOne = Invigilator.builder().id(1L).fullName("GV 1").maxDutySlots(5).build();
        Subject subj = Subject.builder().id(1L).subjectCode("CS101").subjectName("Tin học").isGeneral(false).examFormat("ESSAY").build();
        Room r1 = Room.builder().id(1L).roomCode("A101").capacity(40).roomType("STANDARD").build();
        Room r2 = Room.builder().id(2L).roomCode("A102").capacity(40).roomType("STANDARD").build();

        ExamSession moving = ExamSession.builder().id(1L).examDate(LocalDate.of(2026, 12, 20)).timeSlot(1)
                .room(r1).subject(subj).invigilators(List.of(onlyOne)).registrations(List.of()).build();

        List<Conflict> conflicts = hardConstraintValidator.validateDragDrop(
                moving, LocalDate.of(2026, 12, 21), 2, r2, List.of(), List.of());
        boolean hasHc04 = conflicts.stream().anyMatch(c -> "HC04_INVIGILATOR_COUNT".equals(c.getConflictType()));
        assertTrue(hasHc04,
                "OR-42-10: Kéo-thả ca thi chỉ có 1 giám thị không trả về conflict HC-04 (vì validateDragDrop truyền strictInvigilatorCount=false)!");
    }

    @Test
    @DisplayName("OR-42-11 [P1]: queueAutoScheduling calls runHeuristicSolver via self-invocation bypassing @Transactional")
    void OR_42_11_selfInvocationBypassesTransactional() throws Exception {
        // Structural oracle check directly on source file: ScheduleOptimizationService calls runHeuristicSolver directly on this
        java.nio.file.Path src = java.nio.file.Path.of("src/main/java/com/ess/modules/solver/optimizer/ScheduleOptimizationService.java");
        String code = java.nio.file.Files.readString(src);
        boolean directSelfCall = code.contains("AlgorithmResultDTO result = runHeuristicSolver(jobId, req);");
        assertFalse(directSelfCall,
                "OR-42-11: queueAutoScheduling gọi trực tiếp this.runHeuristicSolver(jobId, req) nên @Transactional bị Spring AOP bỏ qua!");
    }

    @Test
    @DisplayName("OR-42-12 [P2]: solver_jobs.schedule_id must be populated after COMPLETED")
    void OR_42_12_solverJobsScheduleIdIsNull() throws Exception {
        String term = uniqueTerm("JID");
        List<Long> requested = List.of(writtenSubject("MULTIPLE_CHOICE").getId(),
                writtenSubject("MULTIPLE_CHOICE").getId());
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .subjectIds(requested)
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        String jobId = optimizationService.queueAutoScheduling(req);
        AlgorithmResultDTO result = waitForJob(jobId);
        assertEquals("COMPLETED", result.getStatus());

        SolverJob persisted = solverJobRepository.findByJobId(jobId).orElseThrow();
        assertNotNull(persisted.getScheduleId(),
                "OR-42-12: Job đã COMPLETED và tạo ExamSchedule nhưng solver_jobs.schedule_id vẫn là NULL!");
    }

    @Test
    @DisplayName("OR-42-13 [P0]: 26 eligible students vs 25-seat room must return INFEASIBLE reporting 1 seat shortage")
    void OR_42_13_capacityShortageReturnsInfeasibleNotCompleted() throws Exception {
        String term = uniqueTerm("CAP");
        Subject s1 = writtenSubject("MULTIPLE_CHOICE");
        Room room25 = roomRepository.findAll().stream()
                .filter(r -> r.isActive() && r.getCapacity() == 25)
                .findFirst().orElseThrow();

        List<Long> stuIds = new ArrayList<>();
        List<Long> enIds = new ArrayList<>();
        String prefix = "OC" + (System.currentTimeMillis() % 10000);
        try {
            for (int i = 1; i <= 26; i++) {
                String code = prefix + String.format("%02d", i);
                Student st = studentRepository.save(Student.builder().studentCode(code).fullName("SV " + i).className("K46").faculty("CNTT").build());
                stuIds.add(st.getId());
                StudentEnrollment en = studentEnrollmentRepository.save(StudentEnrollment.builder()
                        .student(st).studentCode(code).subjectCode(s1.getSubjectCode()).courseClassCode("LHP_CAP")
                        .semesterId(term).isEligible(true).build());
                enIds.add(en.getId());
            }

            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(LocalDate.of(2026, 12, 20))
                    .endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId()))
                    .availableRoomIds(List.of(room25.getId()))
                    .populationSize(10).maxGenerations(10).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            AlgorithmResultDTO result = waitForJob(jobId);

            assertEquals("INFEASIBLE", result.getStatus(),
                    "26 SV đủ điều kiện nhưng phòng chỉ có 25 chỗ -> phải trả INFEASIBLE, không được bỏ sót 1 SV rồi báo COMPLETED!");
            assertTrue(result.getHardViolations() > 0);
            SolverJob persisted = solverJobRepository.findByJobId(jobId).orElseThrow();
            assertNotNull(persisted.getErrorMessage());
            assertTrue(persisted.getErrorMessage().toLowerCase(Locale.ROOT).contains("thiếu 1 chỗ"),
                    "Thông điệp lỗi phải báo rõ 'thiếu 1 chỗ', thực tế: " + persisted.getErrorMessage());
        } finally {
            studentEnrollmentRepository.deleteAllById(enIds);
            studentRepository.deleteAllById(stuIds);
        }
    }

    @Test
    @DisplayName("OR-42-14 [P1]: Nonexistent subjectIds must be rejected with HTTP 400 before locking term")
    void OR_42_14_nonexistentSubjectIdRejectedWith400() {
        String term = uniqueTerm("BADSUBJ");
        ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                .academicTerm(term)
                .startDate(LocalDate.of(2026, 12, 20))
                .endDate(LocalDate.of(2026, 12, 25))
                .subjectIds(List.of(9999999L))
                .populationSize(10).maxGenerations(10).solutionCount(1)
                .build();

        BusinessException ex = assertThrows(BusinessException.class, () -> optimizationService.queueAutoScheduling(req));
        assertEquals(400, ex.getCode());
        assertFalse(optimizationService.isTermLocked(term));
    }

    @Test
    @DisplayName("OR-42-15 [P1]: Student portal getMyExamSchedule must NOT return unpublished DRAFT schedules")
    void OR_42_15_studentPortalHidesDraftSchedules() throws Exception {
        String term = uniqueTerm("DRAFT");
        Subject s1 = writtenSubject("MULTIPLE_CHOICE");
        String code = "OD" + (System.currentTimeMillis() % 100000);
        Student st = studentRepository.save(Student.builder().studentCode(code).fullName("SV Draft").className("K46").faculty("CNTT").build());
        StudentEnrollment en = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(st).studentCode(code).subjectCode(s1.getSubjectCode()).courseClassCode("LHP_D")
                .semesterId(term).isEligible(true).build());
        try {
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(LocalDate.of(2026, 12, 20))
                    .endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId()))
                    .populationSize(10).maxGenerations(10).solutionCount(2)
                    .build();
            String jobId = optimizationService.queueAutoScheduling(req);
            assertEquals("COMPLETED", waitForJob(jobId).getStatus());
            assertTrue(examScheduleRepository.findAll().stream()
                    .anyMatch(schedule -> term.equals(schedule.getAcademicTerm()) && "DRAFT".equals(schedule.getStatus())));

            assertTrue(studentPortalService.getMyExamSchedule(code).isEmpty(),
                    "Cổng sinh viên không được trả về các phương án DRAFT chưa công bố!");
        } finally {
            studentEnrollmentRepository.deleteById(en.getId());
            studentRepository.deleteById(st.getId());
        }
    }

    @Test
    @DisplayName("OR-42-16 [P0][HC-04]: A non-general essay exam with only 1 active invigilator must return INFEASIBLE")
    void OR_42_16_singleActiveInvigilatorMustReturnInfeasible() throws Exception {
        String term = uniqueTerm("ONEINV");
        Subject s1 = writtenSubject("ESSAY");
        assertFalse(s1.isGeneral(), "Fixture must require two proctors under HC-04");
        assertEquals("ESSAY", s1.getExamFormat());
        Room room25 = roomRepository.findAll().stream().filter(r -> r.isActive() && r.getCapacity() == 25).findFirst().orElseThrow();
        List<Long> allActiveIds = jdbcTemplate.queryForList("SELECT id FROM invigilators WHERE is_active = 1 ORDER BY id", Long.class);
        assertTrue(allActiveIds.size() >= 2);
        List<Long> deactivated = allActiveIds.subList(1, allActiveIds.size());
        String code = "OI" + (System.currentTimeMillis() % 100000);
        Student st = studentRepository.save(Student.builder().studentCode(code).fullName("SV OneInv").className("K46").faculty("CNTT").build());
        StudentEnrollment en = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(st).studentCode(code).subjectCode(s1.getSubjectCode()).courseClassCode("LHP_OI")
                .semesterId(term).isEligible(true).build());
        try {
            for (Long id : deactivated) {
                jdbcTemplate.update("UPDATE invigilators SET is_active = 0 WHERE id = ?", id);
            }
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(LocalDate.of(2026, 12, 20))
                    .endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId()))
                    .availableRoomIds(List.of(room25.getId()))
                    .populationSize(5).maxGenerations(5).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            AlgorithmResultDTO result = waitForJob(jobId);

            assertEquals("INFEASIBLE", result.getStatus(),
                    "Chỉ còn 1 giám thị hoạt động khi HC-04 bật -> phải trả INFEASIBLE, không được xếp phòng 1 giám thị rồi báo COMPLETED!");
            assertTrue(result.getHardViolations() > 0);
            // The real worker rejects this at preflight, not at the later allocation stage.
            assertTrue(result.getBottlenecks().stream().anyMatch(item ->
                    "PROCTOR".equals(item.getCategory()) && item.getDeficitCount() == 1
                            && item.getMessage().contains("[HC-04] Thiếu 1 giám thị hoạt động")));
            SolverJob persisted = solverJobRepository.findByJobId(jobId).orElseThrow();
            assertNull(persisted.getScheduleId());
            assertTrue(persisted.getErrorMessage().contains("[HC-04] Thiếu 1 giám thị hoạt động"));
        } finally {
            for (Long id : deactivated) {
                jdbcTemplate.update("UPDATE invigilators SET is_active = 1 WHERE id = ?", id);
            }
            studentEnrollmentRepository.deleteById(en.getId());
            studentRepository.deleteById(st.getId());
        }
    }

    @Test
    @DisplayName("OR-42-17 [P1][ESS-42]: Eligible (1) < expected_students (26) in 25-seat room must succeed (COMPLETED)")
    void OR_42_17_actualEligibleLowerThanExpectedStudentsSucceeds() throws Exception {
        String term = uniqueTerm("ELIGLOW");
        Subject s1 = writtenSubject("MULTIPLE_CHOICE");
        int origExpected = s1.getExpectedStudents();
        Room room25 = roomRepository.findAll().stream().filter(r -> r.isActive() && r.getCapacity() == 25).findFirst().orElseThrow();
        String code = "OL" + (System.currentTimeMillis() % 100000);
        Student st = studentRepository.save(Student.builder().studentCode(code).fullName("SV Low").className("K46").faculty("CNTT").build());
        StudentEnrollment en = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(st).studentCode(code).subjectCode(s1.getSubjectCode()).courseClassCode("LHP_LOW")
                .semesterId(term).isEligible(true).build());
        try {
            jdbcTemplate.update("UPDATE subjects SET expected_students = 26 WHERE id = ?", s1.getId());
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(LocalDate.of(2026, 12, 20))
                    .endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId()))
                    .availableRoomIds(List.of(room25.getId()))
                    .populationSize(5).maxGenerations(5).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            AlgorithmResultDTO result = waitForJob(jobId);

            assertEquals("COMPLETED", result.getStatus(),
                    "Chỉ có 1 SV đủ điều kiện (dù expected_students=26) với phòng 25 chỗ -> phải thống nhất tính theo sĩ số thực tế (1 <= 25) và trả COMPLETED!");
            assertEquals(0, result.getHardViolations());
        } finally {
            jdbcTemplate.update("UPDATE subjects SET expected_students = ? WHERE id = ?", origExpected, s1.getId());
            studentEnrollmentRepository.deleteById(en.getId());
            studentRepository.deleteById(st.getId());
        }
    }

    @Test
    @DisplayName("OR-42-18 [P1][ESS-42]: Two subjects with distinct students in single slot with 2 free rooms must schedule in parallel")
    void OR_42_18_twoSubjectsScheduledInParallelAcrossTwoFreeRoomsInSameSlot() throws Exception {
        String term = uniqueTerm("PAR2");
        Subject s1 = writtenSubject("MULTIPLE_CHOICE");
        Subject s2 = writtenSubject("MULTIPLE_CHOICE");
        List<Room> theoryRooms = roomRepository.findAll().stream()
                .filter(r -> r.isActive() && r.getCapacity() == 25)
                .toList();
        assertTrue(theoryRooms.size() >= 2);
        Room r1 = theoryRooms.get(0);
        Room r2 = theoryRooms.get(1);

        LocalDate examDay = LocalDate.of(2027, 3, 20);
        // Configure timeframe with ONLY slot 1 enabled on 2027-03-20
        jdbcTemplate.update("INSERT INTO exam_timeframe_configs (start_date, end_date, required_slots) VALUES (?, ?, ?)",
                examDay, examDay, 1);
        Long tfId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM exam_timeframe_configs", Long.class);
        jdbcTemplate.update(
                "INSERT INTO exam_slot_configs (timeframe_id, slot_number, label, start_time, duration_minutes, buffer_minutes, enabled) VALUES "
                        + "(?, 1, 'Ca 1', '07:30:00', 90, 15, 1), "
                        + "(?, 2, 'Ca 2', '09:30:00', 90, 15, 0), "
                        + "(?, 3, 'Ca 3', '13:30:00', 90, 15, 0), "
                        + "(?, 4, 'Ca 4', '15:30:00', 90, 15, 0)",
                tfId, tfId, tfId, tfId);

        String suf = String.valueOf(System.currentTimeMillis() % 100000);
        Student st1 = studentRepository.save(Student.builder().studentCode("P1_" + suf).fullName("SV Song Song 1").className("K46").faculty("CNTT").build());
        Student st2 = studentRepository.save(Student.builder().studentCode("P2_" + suf).fullName("SV Song Song 2").className("K46").faculty("CNTT").build());
        StudentEnrollment en1 = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(st1).studentCode(st1.getStudentCode()).subjectCode(s1.getSubjectCode()).courseClassCode("LHP_P1")
                .semesterId(term).isEligible(true).build());
        StudentEnrollment en2 = studentEnrollmentRepository.save(StudentEnrollment.builder()
                .student(st2).studentCode(st2.getStudentCode()).subjectCode(s2.getSubjectCode()).courseClassCode("LHP_P2")
                .semesterId(term).isEligible(true).build());

        try {
            ScheduleRequestDTO req = ScheduleRequestDTO.builder()
                    .academicTerm(term)
                    .startDate(examDay)
                    .endDate(examDay)
                    .subjectIds(List.of(s1.getId(), s2.getId()))
                    .availableRoomIds(List.of(r1.getId(), r2.getId()))
                    .populationSize(60).maxGenerations(150).solutionCount(1)
                    .build();

            String jobId = optimizationService.queueAutoScheduling(req);
            AlgorithmResultDTO result = waitForJob(jobId);

            assertEquals("COMPLETED", result.getStatus(),
                    "OR-42-18: Có 2 phòng trống trong cùng Ca 1 cho 2 môn (2 SV khác nhau, 8 GT) -> phải xếp song song thành công (COMPLETED), không được trả INFEASIBLE!");
            assertEquals(0, result.getHardViolations());

            ExamSchedule sched = examScheduleRepository.findAll().stream()
                    .filter(s -> term.equals(s.getAcademicTerm())).findFirst().orElseThrow();
            List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(sched.getId());
            assertEquals(2, sessions.size(), "Phải xếp đủ cả 2 môn song song trong cùng ca 1!");
            assertEquals(2, sessions.stream().map(s -> s.getRoom().getId()).distinct().count(),
                    "Hai môn phải được xếp vào 2 phòng khác nhau!");
            assertTrue(sessions.stream().allMatch(s -> examDay.equals(s.getExamDate()) && s.getTimeSlot() == 1));
        } finally {
            jdbcTemplate.update("DELETE FROM exam_slot_configs WHERE timeframe_id = ?", tfId);
            jdbcTemplate.update("DELETE FROM exam_timeframe_configs WHERE id = ?", tfId);
            studentEnrollmentRepository.deleteAllById(List.of(en1.getId(), en2.getId()));
            studentRepository.deleteAllById(List.of(st1.getId(), st2.getId()));
        }
    }
}

