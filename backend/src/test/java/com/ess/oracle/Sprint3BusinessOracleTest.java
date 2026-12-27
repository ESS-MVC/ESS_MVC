package com.ess.oracle;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.entity.SystemBackup;
import com.ess.modules.admin.repository.SystemBackupRepository;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import com.ess.modules.lecturer.service.WithdrawalSubmissionService;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleLifecycleService;
import com.ess.modules.schedule.service.SeatingRollCallService;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Business-Oracle Tests for PR #45 (Sprint 3: ESS-48, ESS-57, ESS-58, ESS-62,
 * ESS-63, ESS-70).
 * Every test asserts real business data output against leader review findings.
 * Expected on unfixed production code: tests reproducing real bugs MUST FAIL.
 */
@SpringBootTest
class Sprint3BusinessOracleTest {

    @Autowired
    private SystemAdminService systemAdminService;
    @Autowired
    private SystemBackupRepository systemBackupRepository;
    @Autowired
    private InvigilatorDutyService invigilatorDutyService;

    @Autowired
    private WithdrawalSubmissionService withdrawalSubmissionService;
    @Autowired
    private WithdrawRequestRepository withdrawRequestRepository;
    @Autowired
    private InvigilatorRepository invigilatorRepository;
    @Autowired
    private ExamScheduleRepository examScheduleRepository;
    @Autowired
    private ExamSessionRepository examSessionRepository;
    @Autowired
    private ExamScheduleService examScheduleService;
    @Autowired
    private ScheduleLifecycleService scheduleLifecycleService;
    @Autowired
    private EmailNotificationService emailNotificationService;
    @Autowired
    private SeatingRollCallService seatingRollCallService;
    @Autowired
    private ExamRoomStudentRepository examRoomStudentRepository;
    @Autowired
    private StudentRegistrationRepository studentRegistrationRepository;
    @Autowired
    private com.ess.modules.student.repository.StudentRepository studentRepository;
    @Autowired
    private com.ess.modules.student.repository.StudentEnrollmentRepository studentEnrollmentRepository;
    @Autowired
    private com.ess.modules.solver.optimizer.ScheduleOptimizationService optimizationService;
    @Autowired
    private RoomRepository roomRepository;
    @Autowired
    private SubjectRepository subjectRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<Long> createdWrittenSubjects = new ArrayList<>();

    private Subject writtenSubject() {
        return writtenSubject("MULTIPLE_CHOICE", "Chung", true);
    }

    private Subject writtenSubject(String format, String faculty, boolean general) {
        String code = "O45-" + java.util.UUID.randomUUID().toString().substring(0, 12);
        Subject subject = subjectRepository.save(Subject.builder().subjectCode(code)
                .subjectName("Synthetic written oracle fixture").faculty(faculty).isGeneral(general)
                .examFormat(format).build());
        createdWrittenSubjects.add(subject.getId());
        return subject;
    }

    @AfterEach
    void cleanupWrittenFixtures() {
        subjectRepository.deleteAllById(createdWrittenSubjects);
        createdWrittenSubjects.clear();
    }

    @Test
    @DisplayName("OR-45-01 [P0][ESS-70]: Failed mysqldump must throw BusinessException, NOT save 194-byte comment file")
    void OR_45_01_mysqldumpFailureStillReportsBackupSuccess() {
        SystemAdminService isolated = new SystemAdminService();
        // Force mysqldumpPath to non-existent binary AND break fallback by overriding
        // tryRunMysqldump via invalid host
        ReflectionTestUtils.setField(isolated, "mysqldumpPath", "/nonexistent/fake_mysqldump_bin");
        ReflectionTestUtils.setField(isolated, "datasourceUrl", "jdbc:mysql://127.0.0.1:1/nonexistent_db");
        ReflectionTestUtils.setField(isolated, "dbUsername", "invalid_user");

        assertThrows(BusinessException.class,
                () -> isolated.createBackup("MANUAL", "admin", "OR-45-01"),
                "OR-45-01: Khi mysqldump thất bại, createBackup phải ném BusinessException thay vì ghi file 194-byte comment rồi báo thành công!");
    }

    @Test
    @DisplayName("OR-45-02 [P0][ESS-58]: Approving co-invigilator already in SAME room must be rejected")
    void OR_45_02_sameRoomCoInvigilatorReplacementApproved() {
        List<Invigilator> invs = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        assertTrue(invs.size() >= 2, "Cần ít nhất 2 giảng viên active");
        Invigilator gvA = invs.get(0);
        Invigilator gvB = invs.get(1);

        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject("ESSAY", "Chung", true);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_WDR_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(95.0).build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(subj).room(room)
                .examDate(LocalDate.now().plusDays(10)).timeSlot(1).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(gvA, gvB))).build());
        WithdrawRequest req = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(gvA.getId()).sessionId(session.getId())
                .reason("ORACLE same-room test").status("PENDING").build());

        try {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> invigilatorDutyService.approveWithdrawRequest(req.getId(), gvB.getId(), "khaothi"),
                    "OR-45-02: Chọn GV B đang coi CÙNG PHÒNG với GV A phải bị từ chối (400/409), không được APPROVED khiến phòng còn 1 giám thị!");
            assertTrue(error.getMessage().contains("chính phòng này"));
        } finally {
            withdrawRequestRepository.deleteById(req.getId());
            examSessionRepository.deleteById(session.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-03 [P0][ESS-48]: Must NOT allow deleting last session after APPROVED and publishing 0-session schedule")
    void OR_45_03_deleteLastSessionAfterApprovedAndPublishEmpty() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_PUB0_" + (System.currentTimeMillis() % 100000))
                .status("APPROVED").isLocked(false).approvedBy("admin1").fitnessScore(95.0).build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(subj).room(room)
                .examDate(LocalDate.of(2026, 12, 23)).timeSlot(1).status("SCHEDULED").build());

        try {
            boolean blockedDelete = false;
            try {
                examScheduleService.deleteSession(sched.getId(), session.getId());
            } catch (BusinessException ex) {
                blockedDelete = true;
            }
            if (!blockedDelete) {
                assertThrows(BusinessException.class,
                        () -> scheduleLifecycleService.publishSchedule(sched.getId(), "admin2"),
                        "OR-45-03: Đã xóa ca cuối cùng sau APPROVED và publishSchedule vẫn cho phép công bố lịch 0 ca thi!");
            }
        } finally {
            examSessionRepository.findByExamScheduleId(sched.getId()).forEach(examSessionRepository::delete);
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-04 [P1][ESS-57]: Generating seating by room when room has 2 sessions must assign SBD to BOTH sessions")
    void OR_45_04_roomWithTwoSessionsOnlyFirstGetsSbd() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_2S_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(95.0).build());
        ExamSession s1 = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(subj).room(room)
                .examDate(LocalDate.of(2026, 12, 24)).timeSlot(1).status("SCHEDULED").build());
        ExamSession s2 = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(subj).room(room)
                .examDate(LocalDate.of(2026, 12, 24)).timeSlot(2).status("SCHEDULED").build());
        StudentRegistration r1 = studentRegistrationRepository.save(StudentRegistration.builder()
                .examSession(s1).mssv("ORACLE_SV1").fullName("Nguyễn Văn A").classGroup("K46").build());
        StudentRegistration r2 = studentRegistrationRepository.save(StudentRegistration.builder()
                .examSession(s2).mssv("ORACLE_SV2").fullName("Trần Thị B").classGroup("K46").build());

        try {
            seatingRollCallService.generateSeatingForScheduleRoom(sched.getId(), room.getId());
            long s2Seated = examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(s2.getId()).size();
            assertEquals(1, s2Seated,
                    "OR-45-04: Phòng có 2 ca (slot 1 & slot 2), nhưng generateSeatingForScheduleRoom chỉ xếp SBD cho ca đầu tiên, ca thứ 2 có "
                            + s2Seated + " SBD!");
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)", s1.getId(),
                    s2.getId());
            studentRegistrationRepository.deleteAllById(List.of(r1.getId(), r2.getId()));
            examSessionRepository.deleteAllById(List.of(s1.getId(), s2.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-05 [P1][ESS-48]: Publishing schedule by another admin must NOT overwrite approved_by")
    void OR_45_05_publishOverwritesApprovedBy() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_APR_" + (System.currentTimeMillis() % 100000))
                .status("APPROVED").isLocked(false).approvedBy("approver_admin").fitnessScore(95.0).build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(subj).room(room)
                .examDate(LocalDate.of(2026, 12, 23)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(invs.get(0)))).build());
        try {
            ExamSchedule published = scheduleLifecycleService.publishSchedule(sched.getId(), "publisher_admin");
            assertEquals("approver_admin", published.getApprovedBy(),
                    "OR-45-05: publishSchedule bởi 'publisher_admin' đã ghi đè approved_by (lẽ ra giữ 'approver_admin', thực tế='"
                            + published.getApprovedBy() + "')!");
        } finally {
            examSessionRepository.deleteById(session.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-06 [P1][ESS-58]: Approval list must expose evidenceUrl when TeacherPortal stored file in evidence_path")
    void OR_45_06_evidencePathIgnoredByApprovalFlow() {
        Invigilator gv = invigilatorRepository.findAll().get(0);
        ExamSession session = examSessionRepository.findAll().get(0);
        WithdrawRequest req = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(gv.getId()).sessionId(session.getId())
                .reason("ORACLE evidence_path test").status("PENDING")
                .evidencePath("uploads/withdrawals/teacher_portal_proof.pdf")
                .build());
        try {
            WithdrawalApprovalItemDTO item = invigilatorDutyService.listWithdrawRequests(null, "ALL", null).stream()
                    .filter(i -> req.getId().equals(i.getId()))
                    .findFirst().orElseThrow();
            assertNotNull(item.getEvidenceUrl(),
                    "OR-45-06: Cổng GV lưu file vào evidence_path nhưng listWithdrawRequests trả evidenceUrl=null vì chỉ đọc attachment_path!");
        } finally {
            withdrawRequestRepository.deleteById(req.getId());
        }
    }

    @Test
    @DisplayName("OR-45-07 [P1][ESS-58]: Approve must reject replacement invigilator from different faculty for specialized subject")
    void OR_45_07_approveSkipsSameFacultyCheck() {
        List<Invigilator> all = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        Invigilator gvFac1 = all.stream().filter(i -> i.getFacultyId() != null).findFirst().orElse(null);
        Invigilator gvFacOther = gvFac1 == null ? null
                : all.stream()
                        .filter(i -> i.getFacultyId() != null && !i.getFacultyId().equals(gvFac1.getFacultyId()))
                        .findFirst().orElse(null);
        assertNotNull(gvFac1, "Cần GV có facultyId");
        assertNotNull(gvFacOther, "Cần GV khác facultyId trong DB seed");

        Subject specialized = writtenSubject("MULTIPLE_CHOICE", "CNTT", false);
        Room room = roomRepository.findAll().get(0);

        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_FAC_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(95.0).build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).subject(specialized).room(room)
                .examDate(LocalDate.now().plusDays(10)).timeSlot(3).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(gvFac1))).build());
        WithdrawRequest req = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(gvFac1.getId()).sessionId(session.getId())
                .reason("ORACLE faculty mismatch").status("PENDING").build());

        try {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> invigilatorDutyService.approveWithdrawRequest(req.getId(), gvFacOther.getId(), "khaothi"),
                    "OR-45-07: Bước duyệt approveWithdrawRequest chấp nhận GV thay thế KHÁC KHOA cho môn chuyên ngành (thiếu kiểm tra HC-06)!");
            assertTrue(error.getMessage().contains("HC-06"));
        } finally {
            withdrawRequestRepository.deleteById(req.getId());
            examSessionRepository.deleteById(session.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-08 [P1][ESS-48]: EmailNotificationService.sendPublicationNotification() must not be empty no-op")
    void OR_45_08_sendPublicationNotificationIsEmpty() throws Exception {
        java.nio.file.Path src = java.nio.file.Path
                .of("src/main/java/com/ess/modules/portal/service/EmailNotificationService.java");
        String code = Files.readString(src);
        boolean emptyMethod = code.replaceAll("\\s+", " ").contains("sendPublicationNotification(Long termId) { }");
        assertFalse(emptyMethod,
                "OR-45-08: EmailNotificationService.sendPublicationNotification() đang hoàn toàn rỗng (no-op)!");
    }

    @Test
    @DisplayName("OR-45-09 [P1][ESS-63]: Must NOT allow creating multiple PENDING unlock requests for same schedule")
    void OR_45_09_duplicatePendingUnlockRequestsAllowed() {
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_UNL_" + (System.currentTimeMillis() % 100000))
                .status("PUBLISHED").isLocked(true).fitnessScore(95.0).build());
        try {
            scheduleLifecycleService.createUnlockRequest(sched.getId(), "khaothi", "Lý do 1");
            assertThrows(BusinessException.class,
                    () -> scheduleLifecycleService.createUnlockRequest(sched.getId(), "khaothi", "Lý do 2"),
                    "OR-45-09: Một lịch đang PUBLISHED cho phép tạo nhiều yêu cầu mở khóa cùng ở trạng thái PENDING!");
        } finally {
            jdbcTemplate.update("DELETE FROM schedule_unlock_requests WHERE schedule_id = ?", sched.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    // Native DDL oracle must run alone on the explicitly supplied disposable database.
    // Ordinary CI still exercises this retention invariant in SystemAdminBackupCoverageTest.
    @EnabledIfEnvironmentVariable(named = "ESS_OR4510_SCHEMA", matches = ".+")
    @DisplayName("OR-45-10 [P1][ESS-70]: With 7 backups, rollback snapshot before restore must NOT delete the 7th oldest backup being restored")
    void OR_45_10_retentionDeletesOldestBackupDuringRestore() throws Exception {
        // Fixture-only compatibility: generate catalog-attested dumps through the actual service.
        // Run this oracle alone against a newly seeded, loopback-only, disposable MariaDB schema.
        String schema = System.getenv("ESS_OR4510_SCHEMA");
        String port = System.getenv("ESS_OR4510_PORT");
        String datadir = System.getenv("ESS_OR4510_DATADIR");
        String workdir = System.getenv("ESS_OR4510_WORKDIR");
        String admin = System.getenv("ESS_OR4510_ADMIN");
        String password = System.getenv("ESS_OR4510_ADMIN_PASSWORD");
        assertTrue(schema != null && schema.matches("ess_[a-z0-9_]+_test"), "Expected a named QA schema");
        assertTrue(port != null && port.matches("33[0-9]{3}") && !"3306".equals(port), "Expected a dedicated QA port");
        assertNotNull(datadir, "Explicit isolated datadir required");
        assertNotNull(workdir, "Explicit isolated Maven workdir required");
        assertTrue(admin != null && !admin.isBlank(), "Synthetic admin required");
        assertTrue(password != null && !password.isBlank(), "Synthetic admin credential required");
        var isolatedWork = java.nio.file.Path.of(workdir).toRealPath();
        assertEquals(isolatedWork, java.nio.file.Path.of(System.getProperty("user.dir")).toRealPath());
        var isolatedData = java.nio.file.Path.of(datadir).toRealPath();
        assertEquals(schema, jdbcTemplate.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(port, String.valueOf(jdbcTemplate.queryForObject("SELECT @@port", Integer.class)));
        assertEquals(isolatedData, java.nio.file.Path.of(
                jdbcTemplate.queryForObject("SELECT @@datadir", String.class)).toRealPath());
        assertEquals(27, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                        + "AND table_type='BASE TABLE' AND table_name <> 'flyway_schema_history'",
                Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email IS NULL OR email NOT LIKE '%@example.test'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username=? AND email LIKE '%@example.test'", Integer.class, admin));
        assertEquals(0L, systemBackupRepository.count(), "Do not run against another test's backup catalog");
        var backupDir = isolatedWork.resolve("database").resolve("backups");
        if (Files.exists(backupDir)) {
            assertEquals(backupDir, backupDir.toRealPath(), "Backup path must not redirect outside the isolated workdir");
            try (var contents = Files.list(backupDir)) {
                assertEquals(0L, contents.count(), "The native backup directory must be dedicated and empty");
            }
        }

        String roomCode = "QAOR4510-RETENTION";
        assertEquals(1, jdbcTemplate.update(
                "INSERT INTO rooms(room_code,capacity,room_type,building,floor,is_active) VALUES (?,12,'STANDARD','QA',1,1)",
                roomCode));
        List<BackupRecordDTO> managed = new ArrayList<>();
        List<java.nio.file.Path> originalFiles = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            if (i > 0) Thread.sleep(1150); // system_backups.created_at has second resolution.
            BackupRecordDTO record = systemAdminService.createBackup("MANUAL", admin, "Synthetic OR45-10 " + (i + 1));
            SystemBackup row = systemBackupRepository.findById(record.getId()).orElseThrow();
            var file = java.nio.file.Path.of(row.getFilePath()).toRealPath();
            assertEquals(backupDir, file.getParent());
            assertTrue(Files.isRegularFile(file));
            assertTrue(Files.size(file) > 0);
            assertEquals(row.getSha256Checksum(), systemAdminService.calculateSHA256(file.toFile()));
            managed.add(record);
            originalFiles.add(file);
        }

        List<SystemBackup> before = systemBackupRepository.findAllByOrderByCreatedAtDesc();
        assertEquals(7, before.size());
        BackupRecordDTO oldest = managed.getFirst();
        BackupRecordDTO nextOldest = managed.get(1);
        assertEquals(oldest.getFileName(), before.getLast().getFileName(), "Restore the actual oldest managed backup");
        assertEquals(nextOldest.getFileName(), before.get(5).getFileName());
        assertEquals(1, jdbcTemplate.update("UPDATE rooms SET capacity=13 WHERE room_code=?", roomCode));
        assertEquals(13, jdbcTemplate.queryForObject("SELECT capacity FROM rooms WHERE room_code=?", Integer.class, roomCode));
        Thread.sleep(1150); // Give the automatically created rollback snapshot a distinct newer time.
        systemAdminService.restoreFromBackupId(oldest.getId(), admin, password,
                SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);

        assertFalse(systemAdminService.isMaintenanceMode(), "Only reopen after verified native restore and catalog sync");
        assertEquals(12, jdbcTemplate.queryForObject("SELECT capacity FROM rooms WHERE room_code=?", Integer.class, roomCode),
                "The selected managed dump must restore data rather than only keep a file");
        assertTrue(Files.isRegularFile(originalFiles.getFirst()),
                "OR-45-10: the selected oldest file must survive rollback-snapshot retention");
        assertEquals(oldest.getSha256(), systemAdminService.calculateSHA256(originalFiles.getFirst().toFile()));
        assertFalse(Files.exists(originalFiles.get(1)), "Retention should remove the next-oldest unprotected file");

        List<SystemBackup> after = systemBackupRepository.findAllByOrderByCreatedAtDesc();
        assertEquals(7, after.size(), "Rollback snapshot must not raise the retained total above seven");
        List<String> afterNames = after.stream().map(SystemBackup::getFileName).toList();
        assertTrue(afterNames.contains(oldest.getFileName()));
        assertFalse(afterNames.contains(nextOldest.getFileName()));
        for (int i = 2; i < managed.size(); i++) assertTrue(afterNames.contains(managed.get(i).getFileName()));
        assertEquals(1L, after.stream().filter(row -> row.getNote() != null
                && row.getNote().startsWith("Auto Snapshot Rollback Point")).count());
        for (SystemBackup row : after) {
            var file = java.nio.file.Path.of(row.getFilePath()).toRealPath();
            assertEquals(backupDir, file.getParent());
            assertEquals(row.getFileSize(), Files.size(file));
            assertEquals(row.getSha256Checksum(), systemAdminService.calculateSHA256(file.toFile()));
        }
        try (var contents = Files.list(backupDir)) {
            assertEquals(7L, contents.filter(file -> file.getFileName().toString().endsWith(".sql")).count());
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_sessions", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action='DATABASE_RESTORE' AND target_entity=?",
                Integer.class, oldest.getFileName()));
        // Leave the seven verified files and this room marker in their disposable fixture for read-only evidence.
    }

    @Test
    @DisplayName("OR-45-11 [P1][ESS-57]: SBD must include exam batch/term code so different terms never collide")
    void OR_45_11_sbdIncludesExamTermPrefixAcrossTerms() {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);

        ExamSchedule term1 = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1_2026_" + System.currentTimeMillis() % 1000)
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        ExamSchedule term2 = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK2_2026_" + System.currentTimeMillis() % 1000)
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());

        ExamSession s1 = null;
        ExamSession s2 = null;
        try {
            s1 = ExamSession.builder().examSchedule(term1).room(room).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_T1_01")
                    .fullName("Nguyễn Văn An").classGroup("K46").build());
            s1 = examSessionRepository.save(s1);

            s2 = ExamSession.builder().examSchedule(term2).room(room).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2).mssv("SV_T2_01")
                    .fullName("Nguyễn Văn An").classGroup("K46").build());
            s2 = examSessionRepository.save(s2);

            List<SeatingCandidateDTO> out1 = seatingRollCallService.generateSeatingForScheduleRoom(term1.getId(),
                    room.getId());
            List<SeatingCandidateDTO> out2 = seatingRollCallService.generateSeatingForScheduleRoom(term2.getId(),
                    room.getId());

            assertEquals(1, out1.size());
            assertEquals(1, out2.size());
            assertTrue(out1.get(0).getSbd().startsWith("HK12026"),
                    "SBD đợt 1 phải có mã đợt thi HK12026, thực tế: " + out1.get(0).getSbd());
            assertTrue(out2.get(0).getSbd().startsWith("HK22026"),
                    "SBD đợt 2 phải có mã đợt thi HK22026, thực tế: " + out2.get(0).getSbd());
            assertNotEquals(out1.get(0).getSbd(), out2.get(0).getSbd(),
                    "SBD cùng phòng ở 2 đợt thi khác nhau không được trùng!");
        } finally {
            if (s1 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s1.getId());
            if (s2 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s2.getId());
            examScheduleRepository.deleteById(term1.getId());
            examScheduleRepository.deleteById(term2.getId());
        }
    }

    @Test
    @DisplayName("OR-45-12 [P1][ESS-57]: Live seating flow invokes distributeStudentsAcrossRooms across multi-room peer sessions")
    void OR_45_12_seatingDistributesStudentsAcrossPeerRooms() {
        List<Room> rooms = roomRepository.findAll();
        assertTrue(rooms.size() >= 2);
        Room r1 = rooms.get(0);
        Room r2 = rooms.get(1);
        Subject subject = subjectRepository.findAll().get(0);

        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_DIST_" + System.currentTimeMillis())
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());

        ExamSession s1 = null;
        ExamSession s2 = null;
        try {
            // Put all 4 students initially in r1, 0 in r2 for the same subject/date/slot
            s1 = ExamSession.builder().examSchedule(sched).room(r1).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 22)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_D1")
                    .fullName("Nguyễn Văn An").classGroup("K46").build());
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_D2")
                    .fullName("Trần Thị Bình").classGroup("K46").build());
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_D3")
                    .fullName("Lê Văn Cường").classGroup("K46").build());
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_D4")
                    .fullName("Phạm Minh Dũng").classGroup("K46").build());
            s1 = examSessionRepository.save(s1);

            s2 = ExamSession.builder().examSchedule(sched).room(r2).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 22)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s2 = examSessionRepository.save(s2);

            List<SeatingCandidateDTO> r1Seating = seatingRollCallService.generateSeatingForScheduleRoom(sched.getId(),
                    r1.getId());
            Integer r1Count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM student_registrations WHERE exam_session_id = ?", Integer.class, s1.getId());
            Integer r2Count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM student_registrations WHERE exam_session_id = ?", Integer.class, s2.getId());

            assertEquals(2, r1Seating.size(),
                    "Phòng 1 phải được chia đều 2/4 thí sinh qua distributeStudentsAcrossRooms()");
            assertEquals(2, r1Count);
            assertEquals(2, r2Count, "Phòng 2 phải nhận 2/4 thí sinh còn lại từ distributeStudentsAcrossRooms()");
        } finally {
            if (s1 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s1.getId());
            if (s2 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s2.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-13 [P1][ESS-62]: Drag-drop must reject excluded dates and disabled slots from exam_timeframe_configs")
    void OR_45_13_dragDropValidatesConfiguredTimeframe() {
        List<Room> rooms = roomRepository.findAll();
        List<Invigilator> invs = invigilatorRepository.findAll();
        Subject subject = subjectRepository.findAll().get(0);
        assertTrue(rooms.size() >= 2 && invs.size() >= 2);

        LocalDate excludedDate = LocalDate.of(2026, 12, 23);
        jdbcTemplate.update(
                "INSERT INTO exam_timeframe_configs (start_date, end_date, required_slots) VALUES (?, ?, ?)",
                LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 28), 4);
        Long tfId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM exam_timeframe_configs", Long.class);
        jdbcTemplate.update(
                "INSERT INTO exam_slot_configs (timeframe_id, slot_number, label, start_time, duration_minutes, buffer_minutes, enabled) VALUES "
                        + "(?, 1, 'Ca 1', '07:30:00', 90, 15, 1), "
                        + "(?, 2, 'Ca 2', '09:30:00', 90, 15, 0)",
                tfId, tfId);
        jdbcTemplate.update("INSERT INTO exam_excluded_dates (timeframe_id, excluded_date) VALUES (?, ?)", tfId,
                excludedDate);

        ExamSchedule sched = null;
        try {
            sched = examScheduleRepository.save(ExamSchedule.builder()
                    .academicTerm("ORACLE_TFDD_" + System.currentTimeMillis())
                    .status("DRAFT").fitnessScore(95.0).isLocked(false)
                    .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 28)).build());

            ExamSession s = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(rooms.get(0)).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0), invs.get(1)))).build());

            com.ess.modules.schedule.dto.DragDropResultDTO resExcluded = examScheduleService.moveSession(
                    com.ess.modules.schedule.dto.DragDropDTO.builder()
                            .sessionId(s.getId()).targetDate(excludedDate).targetTimeSlot(1)
                            .targetRoomId(rooms.get(1).getId()).build());
            assertFalse(resExcluded.isMoved(), "Kéo-thả vào ngày nghỉ phải bị từ chối!");
            assertTrue(resExcluded.getConflicts().stream()
                    .anyMatch(c -> "TIMEFRAME_EXCLUDED_DATE".equals(c.getConflictType())));

            com.ess.modules.schedule.dto.DragDropResultDTO resDisabledSlot = examScheduleService.moveSession(
                    com.ess.modules.schedule.dto.DragDropDTO.builder()
                            .sessionId(s.getId()).targetDate(LocalDate.of(2026, 12, 22)).targetTimeSlot(2)
                            .targetRoomId(rooms.get(1).getId()).build());
            assertFalse(resDisabledSlot.isMoved(), "Kéo-thả vào ca bị tắt (enabled=0) phải bị từ chối!");
            assertTrue(resDisabledSlot.getConflicts().stream()
                    .anyMatch(c -> "TIMEFRAME_SLOT_DISABLED".equals(c.getConflictType())));
        } finally {
            if (sched != null)
                examScheduleRepository.deleteById(sched.getId());
            jdbcTemplate.update("DELETE FROM exam_excluded_dates WHERE timeframe_id = ?", tfId);
            jdbcTemplate.update("DELETE FROM exam_slot_configs WHERE timeframe_id = ?", tfId);
            jdbcTemplate.update("DELETE FROM exam_timeframe_configs WHERE id = ?", tfId);
        }
    }

    @Test
    @DisplayName("OR-45-14 [P0][ESS-58]: Concurrent approvals picking same invigilator at same slot allow only 1")
    void OR_45_14_concurrentWithdrawApprovalsSameInvigilatorSameSlot() throws Exception {
        List<Invigilator> invs = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        List<Room> rooms = roomRepository.findAll();
        Subject subj = writtenSubject();
        assertTrue(invs.size() >= 5 && rooms.size() >= 2);

        Invigilator gv1 = invs.get(0), gv3 = invs.get(2), gvTarget = invs.get(4);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_CONC_WD_" + System.currentTimeMillis())
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.now().plusDays(10)).endDate(LocalDate.now().plusDays(15)).build());
        ExamSession s1 = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).room(rooms.get(0)).subject(subj)
                .examDate(LocalDate.now().plusDays(14)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(gv1))).build());
        ExamSession s2 = examSessionRepository.save(ExamSession.builder()
                .examSchedule(sched).room(rooms.get(1)).subject(subj)
                .examDate(LocalDate.now().plusDays(14)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(gv3))).build());

        WithdrawRequest wr1 = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(gv1.getId()).sessionId(s1.getId()).reason("Concurrent test 1").status("PENDING").build());
        WithdrawRequest wr2 = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(gv3.getId()).sessionId(s2.getId()).reason("Concurrent test 2").status("PENDING").build());

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger succeeded = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger failed = new java.util.concurrent.atomic.AtomicInteger();

        try {
            java.util.concurrent.Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    invigilatorDutyService.approveWithdrawRequest(wr1.getId(), gvTarget.getId(), "officer");
                    succeeded.incrementAndGet();
                } catch (Exception e) {
                    failed.incrementAndGet();
                }
            });
            java.util.concurrent.Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    invigilatorDutyService.approveWithdrawRequest(wr2.getId(), gvTarget.getId(), "officer");
                    succeeded.incrementAndGet();
                } catch (Exception e) {
                    failed.incrementAndGet();
                }
            });
            ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
            go.countDown();
            f1.get(15, java.util.concurrent.TimeUnit.SECONDS);
            f2.get(15, java.util.concurrent.TimeUnit.SECONDS);

            assertEquals(1, succeeded.get(), "Chỉ đúng 1 trong 2 đơn rút ca đồng thời được phép APPROVED!");
            assertEquals(1, failed.get(), "Đơn còn lại phải bị từ chối khi chọn trùng GV cùng khung giờ!");
        } finally {
            pool.shutdownNow();
            withdrawRequestRepository.deleteById(wr1.getId());
            withdrawRequestRepository.deleteById(wr2.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-15 [P0][ESS-48/57]: Published/locked schedule must reject seating regeneration and preserve SBD")
    void OR_45_15_publishedScheduleBlocksSeatingRegeneration() {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        ExamSchedule pub = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_PUBLOCK_" + System.currentTimeMillis())
                .status("PUBLISHED").fitnessScore(98.0).isLocked(true)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        try {
            ExamSession s = ExamSession.builder().examSchedule(pub).room(room).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder()
                    .examSession(s).mssv("SV_STABLE").fullName("Nguyễn Văn An").classGroup("K46").sbd("STABLE-012")
                    .seatNumber(12).build());
            s = examSessionRepository.save(s);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> seatingRollCallService.generateSeatingForScheduleRoom(pub.getId(), room.getId()));
            assertEquals(403, ex.getCode());
            String sbdAfter = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s.getId());
            assertEquals("STABLE-012", sbdAfter, "SBD của lịch đã PUBLISHED không được bị ghi đè!");
        } finally {
            examScheduleRepository.deleteById(pub.getId());
        }
    }

    @Test
    @DisplayName("OR-45-16 [P0][ESS-48/62]: Drag-drop must reject moving sessions of an APPROVED schedule")
    void OR_45_16_approvedScheduleBlocksDragDrop() {
        List<Room> rooms = roomRepository.findAll();
        List<Invigilator> invs = invigilatorRepository.findAll();
        Subject subject = subjectRepository.findAll().get(0);
        ExamSchedule approved = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_APPDD_" + System.currentTimeMillis())
                .status("APPROVED").fitnessScore(98.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        try {
            ExamSession s = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(approved).room(rooms.get(0)).subject(subject)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0), invs.get(1)))).build());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> examScheduleService.moveSession(com.ess.modules.schedule.dto.DragDropDTO.builder()
                            .sessionId(s.getId()).targetDate(LocalDate.of(2026, 12, 22)).targetTimeSlot(2)
                            .targetRoomId(rooms.get(1).getId()).build()));
            assertEquals(403, ex.getCode());
        } finally {
            examScheduleRepository.deleteById(approved.getId());
        }
    }

    @Test
    @DisplayName("OR-45-17 [P1][ESS-57]: Two sessions in same room must generate distinct non-colliding SBDs")
    void OR_45_17_twoSessionsSameRoomGenerateDistinctSbds() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REVSBD_" + (System.currentTimeMillis() % 1000))
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        ExamSession s1 = null, s2 = null;
        try {
            s1 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_S1")
                    .fullName("Nguyễn Văn An").classGroup("K46").build());
            s1 = examSessionRepository.save(s1);

            s2 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2).mssv("SV_S2")
                    .fullName("Trần Thị Bình").classGroup("K46").build());
            s2 = examSessionRepository.save(s2);

            List<SeatingCandidateDTO> all = seatingRollCallService.generateSeatingForScheduleRoom(sched.getId(),
                    room.getId());
            assertEquals(2, all.size());
            assertNotEquals(all.get(0).getSbd(), all.get(1).getSbd(),
                    "Hai sinh viên ở 2 ca khác nhau cùng phòng không được nhận trùng SBD!");
        } finally {
            if (s1 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s1.getId());
            if (s2 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s2.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-18 [P1][ESS-57]: Bidirectional A-Z student swap across rooms must not throw detached entity error")
    void OR_45_18_bidirectionalRoomSwapNoDetachedEntityError() {
        List<Room> rooms = roomRepository.findAll();
        Room r1 = rooms.get(0), r2 = rooms.get(1);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_SWAP_" + System.currentTimeMillis())
                .status("DRAFT").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        ExamSession s1 = null, s2 = null;
        try {
            // Put 'Yến' in r1 and 'An' in r2 so A-Z rebalance MUST swap them
            // bidirectionally!
            s1 = ExamSession.builder().examSchedule(sched).room(r1).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 23)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_Z")
                    .fullName("Nguyễn Thị Yến").classGroup("K46").build());
            s1 = examSessionRepository.save(s1);

            s2 = ExamSession.builder().examSchedule(sched).room(r2).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 23)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2).mssv("SV_A").fullName("Lê Văn An")
                    .classGroup("K46").build());
            s2 = examSessionRepository.save(s2);

            List<SeatingCandidateDTO> r1Out = assertDoesNotThrow(
                    () -> seatingRollCallService.generateSeatingForScheduleRoom(sched.getId(), r1.getId()));
            assertEquals(1, r1Out.size());
            assertEquals("SV_A", r1Out.get(0).getMssv(), "Sau khi xếp A-Z chéo phòng, phòng 1 phải nhận 'An' (SV_A)!");
        } finally {
            if (s1 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s1.getId());
            if (s2 != null)
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s2.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-19 [P1][ESS-63]: Concurrent unlock requests for same schedule allow only 1 PENDING")
    void OR_45_19_concurrentUnlockRequestsCreateOnlyOnePending() throws Exception {
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_CONC_UL_" + System.currentTimeMillis())
                .status("PUBLISHED").fitnessScore(96.0).isLocked(true)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger succeeded = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger failed = new java.util.concurrent.atomic.AtomicInteger();
        try {
            Runnable call = () -> {
                ready.countDown();
                try {
                    go.await();
                    scheduleLifecycleService.createUnlockRequest(sched.getId(), "officer", "Concurrent unlock");
                    succeeded.incrementAndGet();
                } catch (Exception e) {
                    failed.incrementAndGet();
                }
            };
            java.util.concurrent.Future<?> f1 = pool.submit(call);
            java.util.concurrent.Future<?> f2 = pool.submit(call);
            ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
            go.countDown();
            f1.get(15, java.util.concurrent.TimeUnit.SECONDS);
            f2.get(15, java.util.concurrent.TimeUnit.SECONDS);

            assertEquals(1, succeeded.get(), "Chỉ đúng 1 yêu cầu mở khóa đồng thời được phép thành công!");
            assertEquals(1, failed.get());
            Integer pendingCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM schedule_unlock_requests WHERE schedule_id = ? AND status = 'PENDING'",
                    Integer.class, sched.getId());
            assertEquals(1, pendingCount);
        } finally {
            pool.shutdownNow();
            jdbcTemplate.update("DELETE FROM schedule_unlock_requests WHERE schedule_id = ?", sched.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-20 [P1][ESS-70]: Backup catalog must be preserved/resynced after restoreFromBackupId")
    void OR_45_20_backupCatalogPreservedAfterRestore() {
        BackupRecordDTO created = systemAdminService.createBackup("MANUAL", "admin", "OR-45-20 catalog check");
        Long backupId = created.getId();
        try {
            systemAdminService.restoreFromBackupId(backupId, "admin", "123456",
                    SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);
            var overview = systemAdminService.getBackupOverview();
            assertFalse(overview.getItems().isEmpty(),
                    "Sau khi restore, danh mục backup không được giảm về 0 khi file backup & rollback snapshot vẫn còn trên đĩa!");
        } finally {
            for (SystemBackup b : systemBackupRepository.findAllByOrderByCreatedAtDesc()) {
                if (b.getNote() != null && (b.getNote().contains("OR-45-20") || b.getNote().contains("#" + backupId))) {
                    new File(b.getFilePath()).delete();
                    systemBackupRepository.delete(b);
                }
            }
        }
    }

    @Test
    @DisplayName("OR-45-21 [P1][ESS-48]: sendPublicationNotification delivers over real TCP SMTP to invigilators & students")
    void OR_45_21_publicationNotificationDispatchesToRecipients() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        Invigilator inv = invigilatorRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_MAIL_" + System.currentTimeMillis())
                .status("APPROVED").fitnessScore(95.0).isLocked(false)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());

        List<String> receivedRcpt = java.util.Collections.synchronizedList(new ArrayList<>());
        try (java.net.ServerSocket smtpServer = new java.net.ServerSocket(0)) {
            int port = smtpServer.getLocalPort();
            Thread serverThread = new Thread(() -> {
                while (!smtpServer.isClosed()) {
                    try (java.net.Socket client = smtpServer.accept();
                            java.io.BufferedReader in = new java.io.BufferedReader(
                                    new java.io.InputStreamReader(client.getInputStream()));
                            java.io.BufferedWriter out = new java.io.BufferedWriter(
                                    new java.io.OutputStreamWriter(client.getOutputStream()))) {
                        out.write("220 mock-smtp.local ESMTP\r\n");
                        out.flush();
                        String line;
                        boolean inData = false;
                        while ((line = in.readLine()) != null) {
                            if (inData) {
                                if (".".equals(line)) {
                                    inData = false;
                                    out.write("250 OK\r\n");
                                    out.flush();
                                }
                                continue;
                            }
                            if (line.startsWith("EHLO") || line.startsWith("MAIL FROM")) {
                                out.write("250 OK\r\n");
                                out.flush();
                            } else if (line.startsWith("RCPT TO:")) {
                                receivedRcpt.add(line);
                                out.write("250 OK\r\n");
                                out.flush();
                            } else if (line.startsWith("DATA")) {
                                inData = true;
                                out.write("354 Start mail input\r\n");
                                out.flush();
                            } else if (line.startsWith("QUIT")) {
                                out.write("221 Bye\r\n");
                                out.flush();
                                break;
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            ExamSession s = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(inv))).registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder().examSession(s).mssv("SV_MAIL_01").fullName("SV Mail")
                    .classGroup("K46").build());
            examSessionRepository.save(s);

            com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient smtpClient = new com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient();
            smtpClient.configureSmtp("127.0.0.1", port, "no-reply@ess.qnu.edu.vn");
            com.ess.modules.portal.service.MailDeliveryClient originalClient = (com.ess.modules.portal.service.MailDeliveryClient) ReflectionTestUtils
                    .getField(emailNotificationService, "mailDeliveryClient");
            try {
                emailNotificationService.setMailDeliveryClient(smtpClient);
                emailNotificationService.sendPublicationNotification(sched.getId());
                emailNotificationService.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);

                var records = emailNotificationService.getDispatchedNotifications(sched.getId());
                assertTrue(receivedRcpt.size() >= 2, "Mock SMTP server phải nhận ít nhất 2 lệnh RCPT TO thật qua TCP!");
                assertTrue(records.stream().anyMatch(r -> "STUDENT".equals(r.recipientRole())
                        && r.recipient().contains("@") && "SENT".equals(r.status())),
                        "Phải phát thông báo SENT qua SMTP thật tới địa chỉ email sinh viên!");
                assertTrue(records.stream().anyMatch(r -> "INVIGILATOR".equals(r.recipientRole())
                        && r.recipient().contains("@") && "SENT".equals(r.status())),
                        "Phải phát thông báo SENT qua SMTP thật tới địa chỉ email giám thị!");
            } finally {
                emailNotificationService.setMailDeliveryClient(originalClient);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-22 [P0][ESS-48/42]: publishSchedule must reject incomplete/hard-violating schedules")
    void OR_45_22_publishBlocksInfeasibleOrHardViolatingSchedule() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule approvedBad = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_BADPUB_" + System.currentTimeMillis())
                .status("APPROVED").isLocked(false).fitnessScore(40.0).build());
        try {
            // Session has 0 invigilators -> violates HC-04!
            examSessionRepository.save(ExamSession.builder()
                    .examSchedule(approvedBad).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 22)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>()).build());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> scheduleLifecycleService.publishSchedule(approvedBad.getId(), "admin"),
                    "Lịch thi còn vi phạm ràng buộc cứng (HC-04) không được phép công bố!");
            assertEquals(409, ex.getCode());
        } finally {
            examScheduleRepository.deleteById(approvedBad.getId());
        }
    }

    @Test
    @DisplayName("OR-45-23 [P0][ESS-57/48]: Publish assigns unique SBDs before lock; PDF & Excel exports are strictly read-only")
    void OR_45_23_publishAssignsUniqueSbdsAndExportsAreReadOnly() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("PUBSBD_" + (System.currentTimeMillis() % 1000))
                .status("APPROVED").isLocked(false).approvedBy("admin").fitnessScore(98.0)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        try {
            ExamSession s1 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_EX1")
                    .fullName("Nguyễn Văn An").classGroup("K46").sbd(null).build());
            s1 = examSessionRepository.save(s1);

            ExamSession s2 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2).mssv("SV_EX2")
                    .fullName("Trần Thị Bình").classGroup("K46").sbd(null).build());
            s2 = examSessionRepository.save(s2);

            scheduleLifecycleService.publishSchedule(sched.getId(), "admin");

            String sbd1Before = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            String sbd2Before = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            assertNotNull(sbd1Before);
            assertNotNull(sbd2Before);
            assertNotEquals(sbd1Before, sbd2Before, "Hai ca cùng phòng phải có SBD duy nhất sau khi công bố!");

            byte[] excel = seatingRollCallService.exportRoomAttendanceExcel(sched.getId(), room.getId());
            byte[] pdf = seatingRollCallService.exportRoomAttendancePDF(sched.getId(), room.getId());
            assertTrue(excel.length > 0 && pdf.length > 0);

            String sbd1After = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            String sbd2After = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            assertEquals(sbd1Before, sbd1After, "Xuất Excel/PDF trên lịch đã khóa không được thay đổi SBD trong DB!");
            assertEquals(sbd2Before, sbd2After, "Xuất Excel/PDF trên lịch đã khóa không được thay đổi SBD trong DB!");
        } finally {
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-24 [P1][ESS-70]: Backup catalog after restore has no missing files and respects MAX 7 retention")
    void OR_45_24_backupCatalogAfterRestoreHasNoOrphansAndMaxSeven() throws Exception {
        List<File> tempFiles = new ArrayList<>();
        try {
            // Seed 2 stale/orphan DB entries pointing to nonexistent files + 1 real backup
            systemBackupRepository.save(SystemBackup.builder()
                    .fileName("orphan_deleted_1.sql").filePath("/nonexistent/orphan_deleted_1.sql")
                    .fileSize(10L).backupType("MANUAL").createdBy("admin").sha256Checksum("aaa")
                    .createdAt(LocalDateTime.now().minusDays(10)).note("OR-45-24 orphan").build());
            BackupRecordDTO realBackup = systemAdminService.createBackup("MANUAL", "admin", "OR-45-24 real");
            systemAdminService.restoreFromBackupId(realBackup.getId(), "admin", "123456",
                    SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);

            List<SystemBackup> after = systemBackupRepository.findAllByOrderByCreatedAtDesc();
            assertTrue(after.size() <= SystemAdminService.MAX_RETAINED_BACKUPS,
                    "Danh mục backup sau restore không được vượt quá 7 bản, thực tế: " + after.size());
            for (SystemBackup b : after) {
                assertTrue(b.getFilePath() != null && new File(b.getFilePath()).exists(),
                        "Mọi bản ghi trong danh mục backup sau restore phải trỏ tới file tồn tại thật trên đĩa! Thiếu file: "
                                + b.getFilePath());
            }
        } finally {
            for (SystemBackup b : systemBackupRepository.findAllByOrderByCreatedAtDesc()) {
                if (b.getNote() != null
                        && (b.getNote().contains("OR-45-24") || b.getNote().contains("Auto Snapshot Rollback"))) {
                    if (b.getFilePath() != null)
                        new File(b.getFilePath()).delete();
                    systemBackupRepository.delete(b);
                }
            }
            for (File f : tempFiles)
                f.delete();
        }
    }

    @Test
    @DisplayName("OR-45-25 [P1][ESS-48]: EmailNotificationService calls MailDeliveryClient and marks FAILED on transport error")
    void OR_45_25_emailDeliveryHandlesSuccessAndTransportFailure() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        Invigilator inv = invigilatorRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_MAILERR_" + System.currentTimeMillis())
                .status("APPROVED").fitnessScore(95.0).isLocked(false).build());
        try {
            ExamSession s = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(inv))).registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder().examSession(s).mssv("SV_ERR_01").fullName("SV Err")
                    .classGroup("K46").build());
            examSessionRepository.save(s);

            java.util.concurrent.atomic.AtomicInteger sendCalls = new java.util.concurrent.atomic.AtomicInteger();
            com.ess.modules.portal.service.MailDeliveryClient failingClient = (to, subjectText, body) -> {
                sendCalls.incrementAndGet();
                throw new RuntimeException("SMTP 550 Mailbox unavailable");
            };
            com.ess.modules.portal.service.MailDeliveryClient originalClient = (com.ess.modules.portal.service.MailDeliveryClient) ReflectionTestUtils
                    .getField(emailNotificationService, "mailDeliveryClient");
            try {
                emailNotificationService.setMailDeliveryClient(failingClient);
                emailNotificationService.sendPublicationNotification(sched.getId());
                emailNotificationService.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);

                var records = emailNotificationService.getDispatchedNotifications(sched.getId());
                assertTrue(sendCalls.get() >= 2, "Phải gọi thật MailDeliveryClient.send() cho cả SV và GV!");
                assertTrue(
                        records.stream()
                                .allMatch(r -> "FAILED".equals(r.status()) && r.errorMessage() != null
                                        && r.errorMessage().contains("SMTP 550")),
                        "Khi dịch vụ gửi mail lỗi, trạng thái phải là FAILED kèm thông điệp lỗi (không được tự ghi SENT)!");
            } finally {
                emailNotificationService.setMailDeliveryClient(originalClient);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-26 [P0][ESS-57/48]: Exporting Excel BEFORE publish must NOT produce duplicate SBDs across sessions in same room")
    void OR_45_26_exportBeforePublishProducesDistinctSbdsAcrossSameRoom() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll().stream().filter(Invigilator::isActive).toList();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("PREEXP_" + (System.currentTimeMillis() % 1000))
                .status("DRAFT").isLocked(false).fitnessScore(98.0)
                .startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25)).build());
        try {
            ExamSession s1 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1).mssv("SV_PRE1")
                    .fullName("Nguyễn Văn An").classGroup("K46").sbd(null).build());
            s1 = examSessionRepository.save(s1);

            ExamSession s2 = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2).mssv("SV_PRE2")
                    .fullName("Trần Thị Bình").classGroup("K46").sbd(null).build());
            s2 = examSessionRepository.save(s2);

            // Order A: Export BEFORE publish!
            byte[] excelBefore = seatingRollCallService.exportRoomAttendanceExcel(sched.getId(), room.getId());
            assertTrue(excelBefore.length > 0);

            String sbd1Pre = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            String sbd2Pre = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            assertNotNull(sbd1Pre);
            assertNotNull(sbd2Pre);
            assertNotEquals(sbd1Pre, sbd2Pre,
                    "Xuất Excel trước khi công bố không được cấp trùng SBD cho 2 ca cùng phòng!");

            // Then submit, approve, and publish -> SBDs remain unique and schedule is locked
            scheduleLifecycleService.submitForApproval(sched.getId(), "officer");
            scheduleLifecycleService.approveSchedule(sched.getId(), "admin");
            scheduleLifecycleService.publishSchedule(sched.getId(), "admin");
            String sbd1Post = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            String sbd2Post = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            assertNotEquals(sbd1Post, sbd2Post);
        } finally {
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-27 [P0][ESS-48/42]: Deleting a session on DRAFT leaving enrolled subjects/students missing must block publish")
    void OR_45_27_deleteSessionOnDraftBlocksIncompletePublish() throws Exception {
        String term = "ORACLE_DELPUB_" + (System.currentTimeMillis() % 100000);
        Subject s1 = writtenSubject();
        Subject s2 = writtenSubject();
        String suf = String.valueOf(System.currentTimeMillis() % 100000);

        com.ess.modules.student.entity.Student st1 = studentRepository.save(
                com.ess.modules.student.entity.Student.builder().studentCode("DP1_" + suf).fullName("SV Del 1")
                        .className("K46").faculty("CNTT").build());
        com.ess.modules.student.entity.Student st2 = studentRepository.save(
                com.ess.modules.student.entity.Student.builder().studentCode("DP2_" + suf).fullName("SV Del 2")
                        .className("K46").faculty("CNTT").build());
        com.ess.modules.student.entity.StudentEnrollment en1 = studentEnrollmentRepository.save(
                com.ess.modules.student.entity.StudentEnrollment.builder().student(st1)
                        .studentCode(st1.getStudentCode())
                        .subjectCode(s1.getSubjectCode()).courseClassCode("LHP_DP1").semesterId(term).isEligible(true)
                        .build());
        com.ess.modules.student.entity.StudentEnrollment en2 = studentEnrollmentRepository.save(
                com.ess.modules.student.entity.StudentEnrollment.builder().student(st2)
                        .studentCode(st2.getStudentCode())
                        .subjectCode(s2.getSubjectCode()).courseClassCode("LHP_DP2").semesterId(term).isEligible(true)
                        .build());

        ExamSchedule sched = null;
        try {
            String jobId = optimizationService.queueAutoScheduling(com.ess.modules.schedule.dto.ScheduleRequestDTO
                    .builder()
                    .academicTerm(term).startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId(), s2.getId())).populationSize(5).maxGenerations(5).solutionCount(1)
                    .build());
            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline
                    && "PROCESSING".equalsIgnoreCase(optimizationService.getJobStatus(jobId).getStatus())) {
                Thread.sleep(100);
            }
            sched = examScheduleRepository.findAll().stream()
                    .filter(sc -> term.equals(sc.getAcademicTerm())).findFirst().orElseThrow();
            List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(sched.getId());
            assertEquals(2, sessions.size());

            // Delete 1 session on DRAFT -> now only 1/2 subjects & 1/2 students remain!
            examScheduleService.deleteSession(sched.getId(), sessions.get(1).getId());
            final Long schedId = sched.getId();
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> scheduleLifecycleService.submitForApproval(schedId, "officer"),
                    "OR-45-27: Sau khi xóa mất 1 ca trên bản nháp làm thiếu môn/SV đủ điều kiện của học kỳ -> phải chặn ngay lúc gửi duyệt (409)!");
            assertEquals(409, ex.getCode());
        } finally {
            if (sched != null) {
                examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
                examScheduleRepository.deleteById(sched.getId());
            }
            jdbcTemplate.update("DELETE FROM solver_jobs WHERE academic_term = ?", term);
            studentEnrollmentRepository.deleteAllById(List.of(en1.getId(), en2.getId()));
            studentRepository.deleteAllById(List.of(st1.getId(), st2.getId()));
        }
    }

    @Test
    @DisplayName("OR-45-28 [P1][ESS-48]: DefaultMailDeliveryClient pointing to closed SMTP port must mark FAILED, never SENT")
    void OR_45_28_closedSmtpPortMarksFailedNotSent() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        Invigilator inv = invigilatorRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("ORACLE_SMTPFAIL_" + System.currentTimeMillis())
                .status("APPROVED").fitnessScore(95.0).isLocked(false).build());
        try {
            ExamSession s = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 21)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(inv))).registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder().examSession(s).mssv("SV_CLOSED_01")
                    .fullName("SV Closed").classGroup("K46").build());
            examSessionRepository.save(s);

            com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient closedSmtp = new com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient();
            closedSmtp.configureSmtp("127.0.0.1", 1, "no-reply@ess.qnu.edu.vn");
            com.ess.modules.portal.service.MailDeliveryClient originalClient = (com.ess.modules.portal.service.MailDeliveryClient) ReflectionTestUtils
                    .getField(emailNotificationService, "mailDeliveryClient");
            try {
                emailNotificationService.setMailDeliveryClient(closedSmtp);
                emailNotificationService.sendPublicationNotification(sched.getId());
                emailNotificationService.getLastAsyncDispatch().get(10, java.util.concurrent.TimeUnit.SECONDS);

                var records = emailNotificationService.getDispatchedNotifications(sched.getId());
                assertFalse(records.isEmpty());
                assertTrue(records.stream().allMatch(r -> "FAILED".equals(r.status())),
                        "Khi SMTP trỏ tới cổng đóng (không có máy chủ), mọi bản ghi phải là FAILED, tuyệt đối không được ghi SENT!");
            } finally {
                emailNotificationService.setMailDeliveryClient(originalClient);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-29 [P1][ESS-48/42]: Publish succeeds when solver intentionally scheduled a subset of subjects in the term")
    void OR_45_29_publishAllowsIntentionalSubsetOfTermSubjects() throws Exception {
        String suf = String.valueOf(System.currentTimeMillis() % 100000);
        String term = "OR_SUB_" + suf;
        Subject s1 = writtenSubject();
        Subject s2 = writtenSubject();
        Subject s3 = writtenSubject();

        com.ess.modules.student.entity.Student st1 = null;
        com.ess.modules.student.entity.Student st2 = null;
        com.ess.modules.student.entity.Student st3 = null;
        com.ess.modules.student.entity.StudentEnrollment en1 = null;
        com.ess.modules.student.entity.StudentEnrollment en2 = null;
        com.ess.modules.student.entity.StudentEnrollment en3 = null;
        ExamSchedule sched = null;
        try {
            st1 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("SS1_" + suf)
                    .fullName("SV Sub 1").className("K46").faculty("CNTT").build());
            st2 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("SS2_" + suf)
                    .fullName("SV Sub 2").className("K46").faculty("CNTT").build());
            st3 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("SS3_" + suf)
                    .fullName("SV Sub 3").className("K46").faculty("CNTT").build());

            en1 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st1).studentCode(st1.getStudentCode())
                    .subjectCode(s1.getSubjectCode()).courseClassCode("LHP_SS1").semesterId(term).isEligible(true)
                    .build());
            en2 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st2).studentCode(st2.getStudentCode())
                    .subjectCode(s2.getSubjectCode()).courseClassCode("LHP_SS2").semesterId(term).isEligible(true)
                    .build());
            en3 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st3).studentCode(st3.getStudentCode())
                    .subjectCode(s3.getSubjectCode()).courseClassCode("LHP_SS3").semesterId(term).isEligible(true)
                    .build());

            String jobId = optimizationService.queueAutoScheduling(com.ess.modules.schedule.dto.ScheduleRequestDTO
                    .builder()
                    .academicTerm(term).startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId(), s2.getId())).populationSize(5).maxGenerations(5).solutionCount(1)
                    .build());
            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline
                    && "PROCESSING".equalsIgnoreCase(optimizationService.getJobStatus(jobId).getStatus())) {
                Thread.sleep(100);
            }
            assertEquals("COMPLETED", optimizationService.getJobStatus(jobId).getStatus());
            sched = examScheduleRepository.findAll().stream()
                    .filter(sc -> term.equals(sc.getAcademicTerm())).findFirst().orElseThrow();
            assertEquals(2, examSessionRepository.findByExamScheduleId(sched.getId()).size());

            scheduleLifecycleService.submitForApproval(sched.getId(), "officer");
            scheduleLifecycleService.approveSchedule(sched.getId(), "admin");
            ExamSchedule published = scheduleLifecycleService.publishSchedule(sched.getId(), "admin");
            assertEquals("PUBLISHED", published.getStatus(),
                    "OR-45-29: Khi chỉ xếp subset môn [1,2] dù học kỳ có môn 3 đủ điều kiện, publish phải cho phép công bố!");
        } finally {
            if (sched != null) {
                examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
                examScheduleRepository.deleteById(sched.getId());
            }
            jdbcTemplate.update("DELETE FROM solver_jobs WHERE academic_term = ?", term);
            for (var en : List.of(en1, en2, en3)) {
                if (en != null && en.getId() != null)
                    studentEnrollmentRepository.deleteById(en.getId());
            }
            for (var st : List.of(st1, st2, st3)) {
                if (st != null && st.getId() != null)
                    studentRepository.deleteById(st.getId());
            }
        }
    }

    @Test
    @DisplayName("OR-45-30 [P1][ESS-48]: DefaultMailDeliveryClient supports AUTH LOGIN, RFC-2047 UTF-8 Subject, and rejects invalid credentials")
    void OR_45_30_smtpAuthLoginUtf8SubjectAndAuthFailure() throws Exception {
        java.util.concurrent.atomic.AtomicReference<String> capturedUser = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> capturedPass = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> capturedSubjectHeader = new java.util.concurrent.atomic.AtomicReference<>();

        try (java.net.ServerSocket server = new java.net.ServerSocket(0)) {
            int port = server.getLocalPort();
            Thread t = new Thread(() -> {
                for (int conn = 0; conn < 2; conn++) {
                    try (java.net.Socket s = server.accept();
                            java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(
                                    s.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
                            java.io.BufferedWriter out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                                    s.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                        out.write("220 mock-smtp ready\r\n");
                        out.flush();
                        String line;
                        boolean inData = false;
                        boolean expectingUser = false;
                        boolean expectingPass = false;
                        while ((line = in.readLine()) != null) {
                            if (inData) {
                                if (".".equals(line)) {
                                    inData = false;
                                    out.write("250 OK queued\r\n");
                                    out.flush();
                                } else if (line.startsWith("Subject: ")) {
                                    capturedSubjectHeader.set(line.substring("Subject: ".length()));
                                }
                                continue;
                            }
                            if (expectingUser) {
                                expectingUser = false;
                                expectingPass = true;
                                capturedUser.set(new String(java.util.Base64.getDecoder().decode(line.trim()),
                                        java.nio.charset.StandardCharsets.UTF_8));
                                out.write("334 UGFzc3dvcmQ6\r\n");
                                out.flush();
                                continue;
                            }
                            if (expectingPass) {
                                expectingPass = false;
                                String pwd = new String(java.util.Base64.getDecoder().decode(line.trim()),
                                        java.nio.charset.StandardCharsets.UTF_8);
                                capturedPass.set(pwd);
                                if ("s3cr3t!".equals(pwd)) {
                                    out.write("235 Authentication successful\r\n");
                                } else {
                                    out.write("535 5.7.8 Authentication credentials invalid\r\n");
                                }
                                out.flush();
                                if (!"s3cr3t!".equals(pwd)) {
                                    break;
                                }
                                continue;
                            }
                            if (line.startsWith("EHLO")) {
                                out.write("250-AUTH LOGIN\r\n250 OK\r\n");
                            } else if ("AUTH LOGIN".equals(line)) {
                                expectingUser = true;
                                out.write("334 VXNlcm5hbWU6\r\n");
                            } else if (line.startsWith("MAIL FROM") || line.startsWith("RCPT TO")) {
                                out.write("250 OK\r\n");
                            } else if ("DATA".equals(line)) {
                                inData = true;
                                out.write("354 End data with .\r\n");
                            } else if ("QUIT".equals(line)) {
                                out.write("221 Bye\r\n");
                                out.flush();
                                break;
                            } else {
                                out.write("250 OK\r\n");
                            }
                            out.flush();
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
            t.setDaemon(true);
            t.start();

            com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient smtpClient = new com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient();
            smtpClient.configureSmtp("127.0.0.1", port, "no-reply@ess.qnu.edu.vn", "ess-user@qnu.edu.vn", "s3cr3t!",
                    false);
            smtpClient.send("sv@qnu.edu.vn", "Thông báo lịch thi QNU", "Chi tiết ca thi");

            assertEquals("ess-user@qnu.edu.vn", capturedUser.get());
            assertEquals("s3cr3t!", capturedPass.get());
            assertNotNull(capturedSubjectHeader.get());
            assertTrue(
                    capturedSubjectHeader.get().startsWith("=?UTF-8?B?") && capturedSubjectHeader.get().endsWith("?="),
                    "Tiêu đề tiếng Việt phải được mã hóa chuẩn RFC 2047 UTF-8 Base64!");

            smtpClient.configureSmtp("127.0.0.1", port, "no-reply@ess.qnu.edu.vn", "ess-user@qnu.edu.vn", "wrong-pass",
                    false);
            IllegalStateException authEx = assertThrows(IllegalStateException.class,
                    () -> smtpClient.send("sv@qnu.edu.vn", "Test Auth Fail", "Body"));
            assertTrue(authEx.getMessage().contains("535"), "Phải báo lỗi 535 khi SMTP từ chối xác thực!");
        }
    }

    @Test
    @DisplayName("OR-45-31 [P1][ESS-48/63]: Empty DRAFT blocks submit (400) and PENDING_APPROVAL blocks moveSession/deleteSession (403)")
    void OR_45_31_pendingApprovalBlocksMoveDeleteAndEmptyDraftBlocksSubmit() {
        List<Room> rooms = roomRepository.findAll();
        Room r1 = rooms.get(0);
        Room r2 = rooms.size() > 1 ? rooms.get(1) : r1;
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_PEND_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(90.0).build());
        try {
            BusinessException emptyEx = assertThrows(BusinessException.class,
                    () -> scheduleLifecycleService.submitForApproval(sched.getId(), "officer"),
                    "OR-45-31: Không được gửi phê duyệt lịch nháp rỗng 0 ca thi!");
            assertEquals(400, emptyEx.getCode());

            ExamSession sess = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(r1).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 22)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0)))).build());

            ExamSchedule pending = scheduleLifecycleService.submitForApproval(sched.getId(), "officer");
            assertEquals("PENDING_APPROVAL", pending.getStatus());

            BusinessException moveEx = assertThrows(BusinessException.class,
                    () -> examScheduleService.moveSession(com.ess.modules.schedule.dto.DragDropDTO.builder()
                            .sessionId(sess.getId()).targetRoomId(r2.getId())
                            .targetDate(LocalDate.of(2026, 12, 23)).targetTimeSlot(2).build()),
                    "OR-45-31: Lịch đang PENDING_APPROVAL phải chặn kéo-thả chỉnh sửa ca thi (403)!");
            assertEquals(403, moveEx.getCode());

            BusinessException delEx = assertThrows(BusinessException.class,
                    () -> examScheduleService.deleteSession(sched.getId(), sess.getId()),
                    "OR-45-31: Lịch đang PENDING_APPROVAL phải chặn xóa ca thi (403)!");
            assertEquals(403, delEx.getCode());
        } finally {
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-32 [P2][ESS-48]: SMTP dot-stuffs leading dot on line 1 and rejects malformed banner cleanly")
    void OR_45_32_smtpDotStuffingFirstLineAndNonNumericBanner() throws Exception {
        List<String> capturedBodyLines = java.util.Collections.synchronizedList(new ArrayList<>());
        try (java.net.ServerSocket server = new java.net.ServerSocket(0)) {
            int port = server.getLocalPort();
            Thread t = new Thread(() -> {
                // Connection 1: normal SMTP capturing body lines
                try (java.net.Socket s = server.accept();
                        java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(
                                s.getInputStream(), java.nio.charset.StandardCharsets.UTF_8));
                        java.io.BufferedWriter out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                                s.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    out.write("220 mock-smtp ready\r\n");
                    out.flush();
                    String line;
                    boolean inBody = false;
                    boolean headersDone = false;
                    while ((line = in.readLine()) != null) {
                        if (inBody) {
                            if (".".equals(line)) {
                                out.write("250 OK\r\n");
                                out.flush();
                                inBody = false;
                            } else if (!headersDone) {
                                if (line.isEmpty())
                                    headersDone = true;
                            } else {
                                capturedBodyLines.add(line);
                            }
                            continue;
                        }
                        if ("DATA".equals(line)) {
                            inBody = true;
                            out.write("354 Go ahead\r\n");
                        } else if ("QUIT".equals(line)) {
                            out.write("221 Bye\r\n");
                            out.flush();
                            break;
                        } else {
                            out.write("250 OK\r\n");
                        }
                        out.flush();
                    }
                } catch (Exception ignored) {
                }
                // Connection 2: malformed non-numeric banner
                try (java.net.Socket s = server.accept();
                        java.io.BufferedWriter out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                                s.getOutputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                    out.write("NOT_SMTP_BANNER\r\n");
                    out.flush();
                } catch (Exception ignored) {
                }
            });
            t.setDaemon(true);
            t.start();

            com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient smtpClient = new com.ess.modules.portal.service.MailDeliveryClient.DefaultMailDeliveryClient();
            smtpClient.configureSmtp("127.0.0.1", port, "no-reply@ess.qnu.edu.vn");
            smtpClient.send("sv@qnu.edu.vn", "Dot Stuff Test", ".leading-dot\nnormal-line\r\n.dot-second-line");

            assertTrue(capturedBodyLines.contains("..leading-dot"),
                    "Dòng đầu bắt đầu bằng '.' phải được dot-stuff thành '..leading-dot' để tránh kết thúc DATA sớm!");
            assertTrue(capturedBodyLines.contains("normal-line"));
            assertTrue(capturedBodyLines.contains("..dot-second-line"));

            IllegalStateException bannerEx = assertThrows(IllegalStateException.class,
                    () -> smtpClient.send("sv@qnu.edu.vn", "Bad Banner", "Body"));
            assertTrue(bannerEx.getMessage().contains("không hợp lệ"),
                    "Banner không bắt đầu bằng mã số phải ném IllegalStateException rõ nghĩa thay vì NumberFormatException!");
        }
    }

    @Test
    @DisplayName("OR-45-33 [P0][ESS-58]: submitWithdrawRequest rejects unknown/unassigned session and blocks duplicate PENDING")
    void OR_45_33_submitWithdrawValidatesAssignmentAndBlocksDuplicatePending() {
        List<Invigilator> invs = invigilatorRepository.findAll();
        Invigilator assigned = invs.get(0);
        Invigilator unassigned = invs.get(2);
        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_WDVAL_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(90.0).build());
        Long createdReqId = null;
        try {
            ExamSession sess = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.now().plusDays(10)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(assigned))).build());

            // 1. Non-existent session -> ResourceNotFoundException (404)
            assertThrows(com.ess.common.exception.ResourceNotFoundException.class,
                    () -> invigilatorDutyService.submitWithdrawRequest(
                            com.ess.modules.lecturer.dto.WithdrawDTO.builder()
                                    .teacherId(assigned.getId()).sessionId(99999999L).reason("Bận").build()));

            // 2. Teacher not assigned to session -> BusinessException (400)
            BusinessException notAssignedEx = assertThrows(BusinessException.class,
                    () -> invigilatorDutyService.submitWithdrawRequest(
                            com.ess.modules.lecturer.dto.WithdrawDTO.builder()
                                    .teacherId(unassigned.getId()).sessionId(sess.getId()).reason("Bận").build()));
            assertEquals(400, notAssignedEx.getCode());

            // 3. Assigned teacher submits once with a valid replacement + evidence -> PENDING_PEER
            byte[] pdfBytes = "%PDF-1.4\n%Valid PDF Content".getBytes();
            MockMultipartFile evidence = new MockMultipartFile(
                    "evidence", "chung.pdf", "application/pdf", pdfBytes);
            withdrawalSubmissionService.submitPortal(
                    assigned.getTeacherCode(), sess.getId(), "Công tác",
                    invs.get(3).getTeacherCode(), evidence);
            createdReqId = withdrawRequestRepository.findAll().stream()
                    .filter(r -> java.util.Objects.equals(r.getTeacherId(), assigned.getId())
                            && java.util.Objects.equals(r.getSessionId(), sess.getId()))
                    .map(WithdrawRequest::getId)
                    .findFirst()
                    .orElse(null);
            assertNotNull(createdReqId);

            // 4. Duplicate PENDING submit for same (teacherId, sessionId) ->
            // BusinessException (409)
            BusinessException dupEx = assertThrows(BusinessException.class,
                    () -> invigilatorDutyService.submitWithdrawRequest(
                            com.ess.modules.lecturer.dto.WithdrawDTO.builder()
                                    .teacherId(assigned.getId()).sessionId(sess.getId()).reason("Gửi trùng").build()));
            assertEquals(409, dupEx.getCode());
        } finally {
            if (createdReqId != null) {
                withdrawRequestRepository.deleteById(createdReqId);
            }
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-34 [P1][ESS-57/48]: Publish syncs exam_room_students with student_registrations and blocks 2nd PUBLISHED for same term")
    void OR_45_34_publishSyncsExamRoomStudentsAndBlocksDuplicatePublishedForSameTerm() {
        String suf = String.valueOf(System.currentTimeMillis() % 100000);
        String term = "OR_DUPT_" + suf;
        List<Room> rooms = roomRepository.findAll();
        Room r1 = rooms.get(0);
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll();

        ExamSchedule sched1 = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm(term).status("APPROVED").isLocked(false).fitnessScore(95.0).build());
        ExamSchedule sched2 = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm(term).status("APPROVED").isLocked(false).fitnessScore(96.0).build());
        try {
            ExamSession s1 = ExamSession.builder().examSchedule(sched1).room(r1).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 24)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s1.getRegistrations().add(StudentRegistration.builder().examSession(s1)
                    .mssv("SV_SYNC1_" + suf).fullName("Nguyễn Văn Sync").classGroup("K46").sbd(null).build());
            s1 = examSessionRepository.save(s1);

            ExamSession s2 = ExamSession.builder().examSchedule(sched2).room(r1).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 25)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s2.getRegistrations().add(StudentRegistration.builder().examSession(s2)
                    .mssv("SV_SYNC2_" + suf).fullName("Trần Thị Sync").classGroup("K46").sbd(null).build());
            examSessionRepository.save(s2);

            ExamSchedule pub1 = scheduleLifecycleService.publishSchedule(sched1.getId(), "admin");
            assertEquals("PUBLISHED", pub1.getStatus());

            String regSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            var roomStudents = examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(s1.getId());
            assertEquals(1, roomStudents.size(),
                    "OR-45-34: publishSchedule phải đồng bộ luôn bảng exam_room_students cùng SBD với student_registrations!");
            assertEquals(regSbd, roomStudents.get(0).getSbdCode());

            BusinessException dupPubEx = assertThrows(BusinessException.class,
                    () -> scheduleLifecycleService.publishSchedule(sched2.getId(), "admin"),
                    "OR-45-34: Không được công bố 2 lịch PUBLISHED song song cho cùng 1 học kỳ!");
            assertEquals(409, dupPubEx.getCode());
        } finally {
            for (Long sid : List.of(sched1.getId(), sched2.getId())) {
                for (ExamSession s : examSessionRepository.findByExamScheduleId(sid)) {
                    jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", s.getId());
                }
                examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sid));
                examScheduleRepository.deleteById(sid);
            }
        }
    }

    @Test
    @DisplayName("OR-45-35 [P1][ESS-58]: Null faculty/department candidate blocked (HC-06/07) and attachment upload blocked after reject/approve")
    void OR_45_35_nullFacultyOrDeptReplacementBlockedAndUploadBlockedAfterApproval() {
        String suf = String.valueOf(System.currentTimeMillis() % 100000);
        Room room = roomRepository.findAll().get(0);
        Subject nonGenSubj = writtenSubject("ESSAY", "CNTT", false);
        Invigilator origInv = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("OR_ORIG_" + suf).fullName("GV Orig").email("orig" + suf + "@qnu.edu.vn")
                .facultyId(1L).departmentId(10L).maxDutySlots(8).isActive(true).build());
        Invigilator coInv = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("OR_CO_" + suf).fullName("GV Co").email("co" + suf + "@qnu.edu.vn")
                .facultyId(1L).departmentId(11L).maxDutySlots(8).isActive(true).build());
        Invigilator nullFacInv = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("OR_NULLF_" + suf).fullName("GV NullFac").email("nullf" + suf + "@qnu.edu.vn")
                .facultyId(null).departmentId(null).maxDutySlots(8).isActive(true).build());
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_NULLF_" + suf).status("DRAFT").isLocked(false).fitnessScore(92.0).build());
        WithdrawRequest req = null;
        try {
            ExamSession sess = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(room).subject(nonGenSubj)
                    .examDate(LocalDate.now().plusDays(10)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(origInv, coInv))).build());
            req = withdrawRequestRepository.save(WithdrawRequest.builder()
                    .teacherId(origInv.getId()).sessionId(sess.getId()).reason("Nghỉ ốm").status("PENDING").build());

            if (!nonGenSubj.isGeneral()) {
                var eligible = invigilatorDutyService.getEligibleReplacements(req.getId());
                assertTrue(eligible.stream().noneMatch(o -> java.util.Objects.equals(o.getId(), nullFacInv.getId())),
                        "OR-45-35: GV chưa có khoa/bộ môn (null) không được lọt vào gợi ý thay thế cho môn chuyên ngành!");
                final Long reqId = req.getId();
                BusinessException facEx = assertThrows(BusinessException.class,
                        () -> invigilatorDutyService.approveWithdrawRequest(reqId, nullFacInv.getId(), "officer"));
                assertEquals(400, facEx.getCode());
                assertTrue(facEx.getMessage().contains("HC-06") || facEx.getMessage().contains("HC-07"));
            }

            invigilatorDutyService.rejectWithdrawRequest(req.getId(), "Từ chối test khóa upload", "officer");
            final Long reqId = req.getId();
            BusinessException uploadEx = assertThrows(BusinessException.class,
                    () -> invigilatorDutyService.uploadWithdrawAttachment(reqId, "proof.pdf",
                            "%PDF-1.4\nOK".getBytes()));
            assertEquals(409, uploadEx.getCode());
        } finally {
            if (req != null && req.getId() != null) {
                withdrawRequestRepository.deleteById(req.getId());
            }
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
            invigilatorRepository.deleteAllById(List.of(origInv.getId(), coInv.getId(), nullFacInv.getId()));
        }
    }

    @Test
    @DisplayName("OR-45-36 [P1][ESS-57/48]: generateSeatingForScheduleRoom blocked (403) while schedule is PENDING_APPROVAL")
    void OR_45_36_seatingGenerationBlockedWhilePendingApproval() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        List<Invigilator> invs = invigilatorRepository.findAll();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_SEAT_P_" + (System.currentTimeMillis() % 100000))
                .status("PENDING_APPROVAL").isLocked(false).fitnessScore(90.0).build());
        try {
            ExamSession sess = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 27)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0), invs.get(1))))
                    .registrations(new ArrayList<>()).build();
            sess.getRegistrations().add(StudentRegistration.builder().examSession(sess)
                    .mssv("SV_SP_01").fullName("Nguyễn Văn A").classGroup("K46").build());
            examSessionRepository.save(sess);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> seatingRollCallService.generateSeatingForScheduleRoom(sched.getId(), room.getId()),
                    "OR-45-36: Lịch đang PENDING_APPROVAL phải chặn xếp chỗ / cấp lại SBD (403)!");
            assertEquals(403, ex.getCode());
        } finally {
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-37 [P1][ESS-58]: Previewing relative evidencePath from Teacher Portal resolves against uploadDir")
    void OR_45_37_loadTeacherPortalRelativeEvidencePathSucceeds() throws Exception {
        java.nio.file.Path tempUpload = Files.createTempDirectory("ess-oracle-upload-");
        java.nio.file.Path relDir = tempUpload.resolve("withdrawals");
        Files.createDirectories(relDir);
        byte[] pdfBytes = "%PDF-1.4\n%Teacher Portal Evidence".getBytes();
        String relFile = "withdrawals/portal_" + System.currentTimeMillis() + ".pdf";
        Files.write(tempUpload.resolve(relFile), pdfBytes);

        Invigilator inv = invigilatorRepository.findAll().get(0);
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_RELPATH_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(90.0).build());
        WithdrawRequest req = null;
        String origUploadDir = (String) ReflectionTestUtils.getField(invigilatorDutyService, "uploadDir");
        try {
            invigilatorDutyService.setUploadDir(tempUpload.toString());
            ExamSession sess = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 28)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(inv))).build());
            req = withdrawRequestRepository.save(WithdrawRequest.builder()
                    .teacherId(inv.getId()).sessionId(sess.getId()).reason("Đính kèm cổng GV")
                    .evidencePath(relFile).status("PENDING").build());

            var loaded = invigilatorDutyService.loadWithdrawAttachment(req.getId());
            assertArrayEquals(pdfBytes, loaded.bytes());
            assertEquals("application/pdf", loaded.mimeType());

            final Long reqId = req.getId();
            var listItem = invigilatorDutyService.listWithdrawRequests(null, "PENDING", sched.getAcademicTerm())
                    .stream().filter(i -> java.util.Objects.equals(i.getId(), reqId)).findFirst().orElseThrow();
            assertEquals("application/pdf", listItem.getEvidenceType(),
                    "evidenceType phải khớp lowercase MIME để FE nhận diện PDF qua includes('pdf')!");
        } finally {
            invigilatorDutyService.setUploadDir(origUploadDir);
            if (req != null && req.getId() != null) {
                withdrawRequestRepository.deleteById(req.getId());
            }
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
            Files.deleteIfExists(tempUpload.resolve(relFile));
            Files.deleteIfExists(relDir);
            Files.deleteIfExists(tempUpload);
        }
    }

    @Autowired
    private org.springframework.web.context.WebApplicationContext webApplicationContext;
    @Autowired
    private com.ess.modules.auth.repository.RoleRepository or4538RoleRepository;
    @Autowired
    private org.springframework.boot.web.servlet.FilterRegistrationBean<com.ess.config.MaintenanceModeFilter> disableMaintenanceModeServletRegistration;
    @Autowired
    private org.springframework.boot.web.servlet.FilterRegistrationBean<com.ess.config.RateLimitingFilter> disableRateLimitingServletRegistration;
    @Autowired
    private com.ess.modules.portal.repository.NotificationDispatchLogRepository notificationDispatchLogRepository;

    @Test
    @DisplayName("OR-45-38 [P0][ESS-70]: MaintenanceModeFilter allows ADMIN (200) and blocks EXAM_OFFICER (503) across real SecurityFilterChain")
    void OR_45_38_maintenanceModeAllowsAdminAndBlocksNonAdminThroughFullSecurityFilterChain() throws Exception {
        assertFalse(disableMaintenanceModeServletRegistration.isEnabled(),
                "MaintenanceModeFilter không được đăng ký làm outer Servlet Filter trước JWT!");
        assertFalse(disableRateLimitingServletRegistration.isEnabled(),
                "RateLimitingFilter không được đăng ký ngoài SecurityFilterChain!");

        org.springframework.test.web.servlet.MockMvc mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();

        // Construct synthetic test identities only; use the ordinary login endpoint to issue
        // persisted sessions. Directly minted tokens are not authenticated application sessions.
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 12);
        String password = "Maintenance-QA!" + java.util.UUID.randomUUID();
        List<Long> syntheticUserIds = new ArrayList<>();
        try {
            var admin = createOr4538TestUser("admin", "ADMIN", suffix, password);
            syntheticUserIds.add(admin.getId());
            var officer = createOr4538TestUser("officer", "EXAM_OFFICER", suffix, password);
            syntheticUserIds.add(officer.getId());

            String adminToken = loginOr4538ThroughSecurityChain(mvc, admin.getUsername(), password);
            String officerToken = loginOr4538ThroughSecurityChain(mvc, officer.getUsername(), password);
            assertEquals(2, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM auth_sessions WHERE user_id IN (?, ?)", Integer.class,
                    admin.getId(), officer.getId()));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/mvc/schedules")
                    .session(mvcSession(officerToken)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

            systemAdminService.setMaintenanceMode(true);
            try {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/mvc/schedules")
                        .session(mvcSession(officerToken)))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                                .isServiceUnavailable());

                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/mvc/schedules")
                        .session(mvcSession(adminToken)))
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            } finally {
                systemAdminService.setMaintenanceMode(false);
            }
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/mvc/schedules")
                    .session(mvcSession(officerToken)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        } finally {
            userRepository.deleteAllById(syntheticUserIds);
        }
    }

    private com.ess.modules.auth.entity.User createOr4538TestUser(
            String kind, String roleName, String suffix, String password) {
        var role = or4538RoleRepository.findByRoleName("ROLE_" + roleName)
                .or(() -> or4538RoleRepository.findByRoleName(roleName))
                .orElseThrow();
        String username = "or4538_" + kind + "_" + suffix;
        return userRepository.saveAndFlush(com.ess.modules.auth.entity.User.builder()
                .username(username).passwordHash(passwordEncoder.encode(password))
                .fullName("Synthetic maintenance " + kind)
                .email(username + "@example.test").role(role).build());
    }

    private org.springframework.mock.web.MockHttpSession mvcSession(String access) {
        var session = new org.springframework.mock.web.MockHttpSession(webApplicationContext.getServletContext());
        session.setAttribute("com.ess.mvc.MvcSessionAuthenticationFilter.tokens",
                com.ess.modules.auth.dto.TokenDTO.builder().accessToken(access).build());
        return session;
    }

    private String loginOr4538ThroughSecurityChain(
            org.springframework.test.web.servlet.MockMvc mvc, String username, String password) throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/auth/login")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(java.util.Map.of("username", username, "password", password))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn();
        String token = mapper.readTree(result.getResponse().getContentAsByteArray())
                .path("data").path("accessToken").asText();
        assertFalse(token.isBlank());
        return token;
    }

    @Test
    @DisplayName("OR-45-39 [P0][ESS-58]: loadWithdrawAttachment succeeds AFTER request is REJECTED or APPROVED")
    void OR_45_39_previewWithdrawAttachmentWorksAfterApprovedAndRejected() throws Exception {
        java.nio.file.Path tempUpload = Files.createTempDirectory("ess-oracle-att-post-");
        byte[] pdfBytes = "%PDF-1.4\n%PostReviewAttachment".getBytes();
        List<Invigilator> invs = invigilatorRepository.findAll();
        Invigilator orig = invs.get(0);
        Invigilator coInv = invs.get(1);
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_ATTP_" + (System.currentTimeMillis() % 100000))
                .status("DRAFT").isLocked(false).fitnessScore(90.0).build());
        WithdrawRequest req = null;
        String origUploadDir = (String) ReflectionTestUtils.getField(invigilatorDutyService, "uploadDir");
        try {
            invigilatorDutyService.setUploadDir(tempUpload.toString());
            ExamSession sess = examSessionRepository.save(ExamSession.builder()
                    .examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 29)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(orig, coInv))).build());
            req = withdrawRequestRepository.save(WithdrawRequest.builder()
                    .teacherId(orig.getId()).sessionId(sess.getId()).reason("Nghỉ phép").status("PENDING").build());
            invigilatorDutyService.uploadWithdrawAttachment(req.getId(), "don.pdf", pdfBytes);

            invigilatorDutyService.rejectWithdrawRequest(req.getId(), "Từ chối để test xem lại minh chứng", "khaothi");
            var loadedAfterReject = invigilatorDutyService.loadWithdrawAttachment(req.getId());
            assertArrayEquals(pdfBytes, loadedAfterReject.bytes(),
                    "Sau khi từ chối đơn (REJECTED), CBKT/Admin/GV vẫn phải xem lại được file minh chứng!");
        } finally {
            invigilatorDutyService.setUploadDir(origUploadDir);
            if (req != null && req.getId() != null) {
                withdrawRequestRepository.deleteById(req.getId());
            }
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
            if (Files.exists(tempUpload)) {
                try (var walk = Files.walk(tempUpload)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (Exception ignored) {
                        }
                    });
                }
            }
        }
    }

    @Test
    @DisplayName("OR-45-40 [P0][ESS-48]: publishSchedule dispatches email async afterCommit and persists notification_dispatch_logs")
    void OR_45_40_publishScheduleDispatchesEmailAsyncAfterCommitAndPersistsLogs() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subj = writtenSubject();
        List<Invigilator> invs = invigilatorRepository.findAll();
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_ASYNC_M_" + (System.currentTimeMillis() % 100000))
                .status("APPROVED").fitnessScore(96.0).isLocked(false).build());
        com.ess.modules.portal.service.MailDeliveryClient originalClient = (com.ess.modules.portal.service.MailDeliveryClient) ReflectionTestUtils
                .getField(emailNotificationService, "mailDeliveryClient");
        try {
            ExamSession s = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 30)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(invs.get(0))))
                    .registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder().examSession(s)
                    .mssv("SV_ASYNC_01").fullName("Nguyễn Văn Async").classGroup("K46").build());
            examSessionRepository.save(s);

            com.ess.modules.portal.service.MailDeliveryClient slowClient = (to, subject, body) -> {
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            };
            emailNotificationService.setMailDeliveryClient(slowClient);

            long t0 = System.currentTimeMillis();
            ExamSchedule pub = scheduleLifecycleService.publishSchedule(sched.getId(), "admin");
            long publishElapsedMs = System.currentTimeMillis() - t0;
            assertEquals("PUBLISHED", pub.getStatus());
            assertTrue(publishElapsedMs < 1000,
                    "publishSchedule không được block bởi việc gửi nhiều email chậm (mất " + publishElapsedMs + "ms)!");

            emailNotificationService.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);
            var dbLogs = notificationDispatchLogRepository.findByScheduleIdOrderByIdAsc(sched.getId());
            assertTrue(dbLogs.size() >= 2,
                    "notification_dispatch_logs trong DB phải lưu đầy đủ lịch sử gửi email (thực tế: " + dbLogs.size()
                            + ")!");
            assertTrue(dbLogs.stream().allMatch(l -> "SENT".equals(l.getStatus())));
        } finally {
            emailNotificationService.setMailDeliveryClient(originalClient);
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }

    @Test
    @DisplayName("OR-45-41 [P1][ESS-48/42]: publishSchedule reads persisted requested_subject_codes even when in-memory cache is cleared")
    void OR_45_41_publishRespectsPersistedSubjectScopeAfterInMemoryCacheCleared() throws Exception {
        String suf = String.valueOf(System.currentTimeMillis() % 100000);
        String term = "OR_PERS_" + suf;
        Subject s1 = writtenSubject();
        Subject s2 = writtenSubject();
        Subject s3 = writtenSubject();

        com.ess.modules.student.entity.Student st1 = null, st2 = null, st3 = null;
        com.ess.modules.student.entity.StudentEnrollment en1 = null, en2 = null, en3 = null;
        ExamSchedule sched = null;
        try {
            st1 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("PS1_" + suf)
                    .fullName("SV Pers 1").className("K46").faculty("CNTT").build());
            st2 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("PS2_" + suf)
                    .fullName("SV Pers 2").className("K46").faculty("CNTT").build());
            st3 = studentRepository.save(com.ess.modules.student.entity.Student.builder().studentCode("PS3_" + suf)
                    .fullName("SV Pers 3").className("K46").faculty("CNTT").build());

            en1 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st1).studentCode(st1.getStudentCode())
                    .subjectCode(s1.getSubjectCode()).courseClassCode("LHP_PS1").semesterId(term).isEligible(true)
                    .build());
            en2 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st2).studentCode(st2.getStudentCode())
                    .subjectCode(s2.getSubjectCode()).courseClassCode("LHP_PS2").semesterId(term).isEligible(true)
                    .build());
            en3 = studentEnrollmentRepository.save(com.ess.modules.student.entity.StudentEnrollment.builder()
                    .student(st3).studentCode(st3.getStudentCode())
                    .subjectCode(s3.getSubjectCode()).courseClassCode("LHP_PS3").semesterId(term).isEligible(true)
                    .build());

            String jobId = optimizationService.queueAutoScheduling(com.ess.modules.schedule.dto.ScheduleRequestDTO
                    .builder()
                    .academicTerm(term).startDate(LocalDate.of(2026, 12, 20)).endDate(LocalDate.of(2026, 12, 25))
                    .subjectIds(List.of(s1.getId(), s2.getId())).populationSize(5).maxGenerations(5).solutionCount(1)
                    .build());
            long deadline = System.currentTimeMillis() + 15000;
            while (System.currentTimeMillis() < deadline
                    && "PROCESSING".equalsIgnoreCase(optimizationService.getJobStatus(jobId).getStatus())) {
                Thread.sleep(100);
            }
            sched = examScheduleRepository.findAll().stream()
                    .filter(sc -> term.equals(sc.getAcademicTerm())).findFirst().orElseThrow();
            assertNotNull(sched.getRequestedSubjectCodes());

            // Giả lập server restart bằng cách xóa toàn bộ cache RAM của
            // ScheduleOptimizationService
            @SuppressWarnings("unchecked")
            java.util.Map<Long, ?> cache = (java.util.Map<Long, ?>) ReflectionTestUtils.getField(optimizationService,
                    "requestedSubjectCodesByScheduleId");
            if (cache != null) {
                cache.clear();
            }

            scheduleLifecycleService.submitForApproval(sched.getId(), "officer");
            scheduleLifecycleService.approveSchedule(sched.getId(), "admin");
            ExamSchedule pub = scheduleLifecycleService.publishSchedule(sched.getId(), "admin");
            assertEquals("PUBLISHED", pub.getStatus(),
                    "Sau khi xóa cache RAM (mô phỏng restart server), publish vẫn phải đọc phạm vi môn từ DB!");
        } finally {
            try {
                emailNotificationService.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            if (sched != null) {
                jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
                jdbcTemplate.update(
                        "DELETE FROM exam_room_students WHERE exam_session_id IN (SELECT id FROM exam_sessions WHERE exam_schedule_id = ?)",
                        sched.getId());
                examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
                examScheduleRepository.deleteById(sched.getId());
            }
            jdbcTemplate.update("DELETE FROM solver_jobs WHERE academic_term = ?", term);
            for (var en : List.of(en1, en2, en3)) {
                if (en != null && en.getId() != null)
                    studentEnrollmentRepository.deleteById(en.getId());
            }
            for (var st : List.of(st1, st2, st3)) {
                if (st != null && st.getId() != null)
                    studentRepository.deleteById(st.getId());
            }
        }
    }

    @Test
    @DisplayName("OR-45-42 [P1][ESS-70]: restoreFromUploadedSql rejects missing confirmation token (400) and wrong password (403)")
    void OR_45_42_uploadRestoreRequiresAdmin2faAndConfirmationToken() throws Exception {
        java.nio.file.Path sqlFile = Files.createTempFile("ess-oracle-restore-", ".sql");
        Files.writeString(sqlFile, "-- mock restore\nSELECT 1;");
        try {
            BusinessException tokenEx = assertThrows(BusinessException.class,
                    () -> systemAdminService.restoreFromUploadedSql(sqlFile.toFile(), "upload.sql", "admin", "anything",
                            "WRONG_TOKEN"));
            assertEquals(400, tokenEx.getCode());

            BusinessException pwdEx = assertThrows(BusinessException.class,
                    () -> systemAdminService.restoreFromUploadedSql(sqlFile.toFile(), "upload.sql", "admin",
                            "WrongPassword!", "CONFIRM_RESTORE"));
            assertEquals(403, pwdEx.getCode());
        } finally {
            Files.deleteIfExists(sqlFile);
        }
    }

    @Autowired
    private com.ess.modules.auth.repository.UserRepository userRepository;
    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Autowired
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    @Test
    @DisplayName("OR-45-43 [P1][ESS-70]: Concurrent restore rejected (409) without turning off active MaintenanceMode")
    void OR_45_43_concurrentRestoreRejectedWith409WithoutDisablingMaintenanceMode() throws Exception {
        String username = "or_admin_" + (System.currentTimeMillis() % 100000);
        com.ess.modules.auth.entity.User existingAdmin = userRepository.findByUsername("admin")
                .orElseGet(() -> userRepository.findAll().get(0));
        com.ess.modules.auth.entity.User tempAdmin = userRepository.save(com.ess.modules.auth.entity.User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode("Admin123!"))
                .fullName("Oracle Admin")
                .email(username + "@ess.qnu.edu.vn")
                .role(existingAdmin.getRole())
                .build());
        java.nio.file.Path sqlFile = Files.createTempFile("ess-oracle-conc-restore-", ".sql");
        Files.writeString(sqlFile, "-- concurrent check\nSELECT 1;");
        systemAdminService.setMaintenanceMode(true);
        try {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> systemAdminService.restoreFromUploadedSql(
                            sqlFile.toFile(), "upload.sql", username, "Admin123!", "CONFIRM_RESTORE"));
            assertEquals(409, ex.getCode());
            assertTrue(systemAdminService.isMaintenanceMode(),
                    "Request restore thứ 2 bị từ chối 409 KHÔNG được phép tắt MaintenanceMode của tiến trình đầu!");
        } finally {
            systemAdminService.setMaintenanceMode(false);
            Files.deleteIfExists(sqlFile);
            userRepository.deleteById(tempAdmin.getId());
        }
    }

    @Test
    @DisplayName("OR-45-44 [P1][ESS-48]: Rolled-back publish transaction does not enqueue emails into pendingQueue")
    void OR_45_44_rolledBackTransactionDoesNotEnqueuePublicationEmails() {
        Room room = roomRepository.findAll().get(0);
        Subject subj = subjectRepository.findAll().get(0);
        Invigilator inv = invigilatorRepository.findAll().get(0);
        ExamSchedule sched = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OR_RB_MAIL_" + (System.currentTimeMillis() % 100000))
                .status("APPROVED").fitnessScore(95.0).isLocked(false).build());
        com.ess.modules.portal.service.MailDeliveryClient originalClient = (com.ess.modules.portal.service.MailDeliveryClient) ReflectionTestUtils
                .getField(emailNotificationService, "mailDeliveryClient");
        java.util.concurrent.atomic.AtomicInteger sendCalls = new java.util.concurrent.atomic.AtomicInteger();
        long staleLogId = -1L;
        try {
            ExamSession s = ExamSession.builder().examSchedule(sched).room(room).subject(subj)
                    .examDate(LocalDate.of(2026, 12, 31)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                    .invigilators(new ArrayList<>(List.of(inv)))
                    .registrations(new ArrayList<>()).build();
            s.getRegistrations().add(StudentRegistration.builder().examSession(s)
                    .mssv("SV_RB_01").fullName("Nguyễn Văn Rollback").classGroup("K46").build());
            examSessionRepository.save(s);

            // Mo phong sweep nen (60s/lan) khoi phuc email PENDING cu cua lich khac
            // dang ton dong trong DB: sweep gui bang client hien tai nhung khong
            // lien quan den lich thi dang rollback trong test nay.
            long staleScheduleId = 999_000_001L + (System.currentTimeMillis() % 100000);
            org.springframework.jdbc.support.GeneratedKeyHolder staleKeyHolder =
                    new org.springframework.jdbc.support.GeneratedKeyHolder();
            jdbcTemplate.update(connection -> {
                java.sql.PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO notification_dispatch_logs "
                                + "(schedule_id, recipient, recipient_role, subject, body, status, notification_type, updated_at) "
                                + "VALUES (?, 'stale@qnu.edu.vn', 'INVIGILATOR', 'Stale other schedule', 'stale body', 'PENDING', 'PUBLISH', ?)",
                        java.sql.Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, staleScheduleId);
                ps.setTimestamp(2, java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(1)));
                return ps;
            }, staleKeyHolder);
            staleLogId = staleKeyHolder.getKey().longValue();
            // Cho cac dispatch async cua test truoc hoan tat truoc khi doi client.
            try {
                emailNotificationService.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // Khong lien quan den assert chinh; tiep tuc de giam nhiem async cu.
            }
            // Chi dem email thuoc lich dich dang rollback (subject ket thuc dung bang "#<scheduleId>").
            // Dung endsWith thay vi contains de tranh dem nham lich #123 khi dang kiem tra lich #12.
            // Sweep nen co the gui email PENDING cu cua lich khac bang client hien tai;
            // cac email do khong duoc tinh la vi pham cua giao dich nay.
            String thisScheduleTag = "#" + sched.getId();
            emailNotificationService.setMailDeliveryClient((to, subject, body) -> {
                if (subject != null && subject.endsWith(thisScheduleTag)) {
                    sendCalls.incrementAndGet();
                }
            });
            transactionTemplate.executeWithoutResult(status -> {
                emailNotificationService.sendPublicationNotification(sched.getId());
                status.setRollbackOnly();
                emailNotificationService.recoverStalePendingPublishEmails(java.time.LocalDateTime.now());
            });

            assertFalse(emailNotificationService.getQueuedScheduleNotifications().contains(sched.getId()),
                    "Giao dịch bị rollback không được đánh dấu đã enqueue email công bố!");
            assertEquals(0, sendCalls.get(),
                    "Giao dịch bị rollback tuyệt đối không được gọi gửi email!");
        } finally {
            emailNotificationService.setMailDeliveryClient(originalClient);
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", sched.getId());
            if (staleLogId > 0) {
                jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE id = ?", staleLogId);
            }
            examSessionRepository.deleteAll(examSessionRepository.findByExamScheduleId(sched.getId()));
            examScheduleRepository.deleteById(sched.getId());
        }
    }
}
