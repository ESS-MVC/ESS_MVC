package com.ess.modules.schedule;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.entity.NotificationDispatchLog;
import com.ess.modules.portal.repository.NotificationDispatchLogRepository;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.portal.service.MailDeliveryClient;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleLifecycleService;
import com.ess.modules.schedule.service.SeatingRollCallService;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.StudentPortalService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@DisplayName("[ESS-65][ESS-66] Real MySQL 8.0 Concurrency & Unique Constraint Verification")
class Sprint3ReviewConcurrencyRealDbTest {

    @Autowired
    private SeatingRollCallService seatingRollCallService;

    @Autowired
    private ExamScheduleRepository examScheduleRepository;

    @Autowired
    private ExamSessionRepository examSessionRepository;

    @Autowired
    private ExamRoomStudentRepository examRoomStudentRepository;

    @Autowired
    private NotificationDispatchLogRepository notificationDispatchLogRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private InvigilatorRepository invigilatorRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EmailNotificationService emailNotificationService;

    @Autowired
    private MailDeliveryClient defaultMailDeliveryClient;

    @Autowired
    private StudentPortalService studentPortalService;

    @Autowired
    private ExamScheduleService examScheduleService;

    @Autowired
    private ScheduleLifecycleService scheduleLifecycleService;

    @Autowired
    private DataSource dataSource;

    @Value("${spring.datasource.username:root}")
    private String datasourceUsername;

    @Value("${spring.datasource.password:}")
    private String datasourcePassword;

    @Test
    @DisplayName("[Review #1] Two separate EmailNotificationService instances concurrently scanning MySQL send strictly 1 reminder per recipient")
    void concurrentMultiInstanceReminderScan_SendsStrictlyOnceViaDbUniqueConstraint() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        Invigilator inv = invigilatorRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 1, 20);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REM_CONC_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .isLocked(true)
                .startDate(examDate.minusDays(1))
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule)
                .room(room)
                .subject(subject)
                .examDate(examDate)
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(inv)))
                .registrations(new ArrayList<>())
                .build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session)
                .mssv("SV_CONC_REM_01")
                .fullName("Nguyễn Văn Concurrency")
                .classGroup("CNTT46A")
                .sbd("REM_A101_001")
                .seatNumber(1)
                .build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            AtomicInteger smtpDeliveries = new AtomicInteger();
            MailDeliveryClient countingClient = (to, subj, body) -> smtpDeliveries.incrementAndGet();

            EmailNotificationService nodeA = new EmailNotificationService();
            nodeA.setExamSessionRepository(examSessionRepository);
            nodeA.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeA.setTransactionManager(transactionManager);
            nodeA.setMailDeliveryClient(countingClient);
            nodeA.setRetryBackoffMs(0L);

            EmailNotificationService nodeB = new EmailNotificationService();
            nodeB.setExamSessionRepository(examSessionRepository);
            nodeB.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeB.setTransactionManager(transactionManager);
            nodeB.setMailDeliveryClient(countingClient);
            nodeB.setRetryBackoffMs(0L);

            LocalDateTime referenceNow = LocalDateTime.of(2027, 1, 19, 7, 0);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> f1 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeA.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                Future<Integer> f2 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeB.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                int totalSent = f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS);
                assertEquals(2, totalSent, "Exactly 1 student + 1 invigilator reminder must be sent across both nodes");
                assertEquals(2, smtpDeliveries.get(), "SMTP must be invoked exactly twice total (zero duplicates)");
            } finally {
                pool.shutdownNow();
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review #2] Concurrent autoSortAndGenerateSbd across two different sessions in the SAME room produces 100% distinct SBDs and DB enforces unique constraint")
    void concurrentMultiSessionSbdGeneration_ProducesZeroCollisionsAndEnforcesDbUniqueKey() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 2, 10);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2027-2028")
                .status("DRAFT")
                .isLocked(false)
                .startDate(examDate)
                .endDate(examDate.plusDays(2))
                .build());

        ExamSession s1 = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s1.getRegistrations().add(StudentRegistration.builder().examSession(s1)
                .mssv("SBD_C1_01").fullName("Lê Thị An").classGroup("CNTT46A").build());
        s1.getRegistrations().add(StudentRegistration.builder().examSession(s1)
                .mssv("SBD_C1_02").fullName("Trần Văn Bình").classGroup("CNTT46A").build());
        ExamSession savedS1 = examSessionRepository.save(s1);

        ExamSession s2 = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s2.getRegistrations().add(StudentRegistration.builder().examSession(s2)
                .mssv("SBD_C2_01").fullName("Nguyễn Hoàng Cường").classGroup("CNTT46B").build());
        s2.getRegistrations().add(StudentRegistration.builder().examSession(s2)
                .mssv("SBD_C2_02").fullName("Phạm Minh Đức").classGroup("CNTT46B").build());
        ExamSession savedS2 = examSessionRepository.save(s2);

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<List<SeatingCandidateDTO>> f1 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return seatingRollCallService.autoSortAndGenerateSbd(savedS1.getId());
                });
                Future<List<SeatingCandidateDTO>> f2 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return seatingRollCallService.autoSortAndGenerateSbd(savedS2.getId());
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                List<SeatingCandidateDTO> c1 = f1.get(15, TimeUnit.SECONDS);
                List<SeatingCandidateDTO> c2 = f2.get(15, TimeUnit.SECONDS);

                Set<String> allSbds = new HashSet<>();
                c1.forEach(c -> assertTrue(allSbds.add(c.getSbd()), "Duplicate SBD in session 1: " + c.getSbd()));
                c2.forEach(c -> assertTrue(allSbds.add(c.getSbd()), "Duplicate SBD across sessions: " + c.getSbd()));
                assertEquals(4, allSbds.size(), "All 4 students across both concurrent sessions must receive unique SBDs");

                String duplicateSbd = c1.get(0).getSbd();
                assertThrows(DataIntegrityViolationException.class, () ->
                        examRoomStudentRepository.saveAndFlush(ExamRoomStudent.builder()
                                .examSessionId(savedS2.getId())
                                .examScheduleId(schedule.getId())
                                .mssv("SBD_DUP_TEST")
                                .fullName("Duplicate Guard")
                                .classGroup("CNTT46B")
                                .seatNumber(99)
                                .sbdCode(duplicateSbd)
                                .build()),
                        "MySQL uk_room_student_schedule_sbd must reject duplicate SBD within the same schedule");

                assertThrows(DataIntegrityViolationException.class, () ->
                        jdbcTemplate.update(
                                "INSERT INTO student_registrations (exam_session_id, mssv, full_name, class_group, sbd, seat_number) "
                                        + "VALUES (?, 'SBD_REG_DUP', 'Reg Duplicate Guard', 'CNTT46B', ?, 99)",
                                savedS2.getId(), duplicateSbd),
                        "MySQL uk_student_reg_schedule_sbd + trigger must reject duplicate SBD in student_registrations within the same schedule");

                // Multiple NULL/blank SBDs on DRAFT students in the same schedule must still be permitted
                jdbcTemplate.update(
                        "INSERT INTO student_registrations (exam_session_id, mssv, full_name, class_group, sbd, seat_number) "
                                + "VALUES (?, 'SBD_NULL_1', 'Bùi Văn A', 'CNTT46A', NULL, NULL), "
                                + "(?, 'SBD_NULL_2', 'Trần Văn Z', 'CNTT46A', '   ', NULL)",
                        savedS1.getId(), savedS1.getId());

                // Re-running autoSortAndGenerateSbd after adding a student that shifts existing SBDs must succeed without unique-swap collision
                List<SeatingCandidateDTO> resorted = seatingRollCallService.autoSortAndGenerateSbd(savedS1.getId());
                assertEquals(4, resorted.size());
                assertEquals("SBD_NULL_1", resorted.get(0).getMssv());
            } finally {
                pool.shutdownNow();
            }
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)",
                    savedS1.getId(), savedS2.getId());
            examSessionRepository.deleteById(savedS1.getId());
            examSessionRepository.deleteById(savedS2.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review #4] Two nodes racing to reclaim an expired PENDING reminder send strictly once via MySQL atomic update")
    void stalePendingReminderReclaim_ConcurrentMultiNode_SendsStrictlyOnce() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 3, 15);
        LocalDateTime referenceNow = LocalDateTime.of(2027, 3, 14, 7, 0);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REM_STALE_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .isLocked(true)
                .startDate(examDate.minusDays(1))
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule)
                .room(room)
                .subject(subject)
                .examDate(examDate)
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>())
                .registrations(new ArrayList<>())
                .build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session)
                .mssv("SV_STALE_01")
                .fullName("Nguyễn Thị Khôi Phục")
                .classGroup("CNTT46A")
                .sbd("STALE_A101_001")
                .seatNumber(1)
                .build());
        ExamSession savedSession = examSessionRepository.save(session);

        NotificationDispatchLog stuckPending = notificationDispatchLogRepository.saveAndFlush(
                NotificationDispatchLog.builder()
                        .scheduleId(schedule.getId())
                        .sessionId(savedSession.getId())
                        .notificationType("REMINDER_24H")
                        .examLabel("Stale Reminder")
                        .recipient("sv_stale_01@student.qnu.edu.vn")
                        .recipientRole("STUDENT")
                        .subject("[ESS] Nhắc lịch thi")
                        .body("Stale body")
                        .status("PENDING")
                        .retryCount(0)
                        .dispatchedAt(referenceNow.minusMinutes(20))
                        .updatedAt(referenceNow.minusMinutes(20))
                        .build()
        );
        jdbcTemplate.update("UPDATE notification_dispatch_logs SET updated_at = ? WHERE id = ?",
                java.sql.Timestamp.valueOf(referenceNow.minusMinutes(20)), stuckPending.getId());

        try {
            AtomicInteger smtpDeliveries = new AtomicInteger();
            MailDeliveryClient countingClient = (to, subj, body) -> smtpDeliveries.incrementAndGet();

            EmailNotificationService nodeA = new EmailNotificationService();
            nodeA.setExamSessionRepository(examSessionRepository);
            nodeA.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeA.setTransactionManager(transactionManager);
            nodeA.setMailDeliveryClient(countingClient);
            nodeA.setRetryBackoffMs(0L);

            EmailNotificationService nodeB = new EmailNotificationService();
            nodeB.setExamSessionRepository(examSessionRepository);
            nodeB.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeB.setTransactionManager(transactionManager);
            nodeB.setMailDeliveryClient(countingClient);
            nodeB.setRetryBackoffMs(0L);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> f1 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeA.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                Future<Integer> f2 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeB.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                int totalSent = f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS);
                assertEquals(1, totalSent, "Expired PENDING reminder must be reclaimed and sent strictly once");
                assertEquals(1, smtpDeliveries.get());
                String finalStatus = jdbcTemplate.queryForObject(
                        "SELECT status FROM notification_dispatch_logs WHERE id = ?", String.class, stuckPending.getId());
                assertEquals("SENT", finalStatus);
            } finally {
                pool.shutdownNow();
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review #6] Two nodes racing to retry a FAILED reminder send strictly once via atomic FAILED->PENDING CAS")
    void failedReminderRetry_ConcurrentMultiNode_SendsStrictlyOnceViaCas() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 4, 15);
        LocalDateTime referenceNow = LocalDateTime.of(2027, 4, 14, 7, 0);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REM_FAIL_CAS_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .isLocked(true)
                .startDate(examDate.minusDays(1))
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule)
                .room(room)
                .subject(subject)
                .examDate(examDate)
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>())
                .registrations(new ArrayList<>())
                .build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session)
                .mssv("SV_FAIL_CAS_01")
                .fullName("Trần Văn Retry CAS")
                .classGroup("CNTT46A")
                .sbd("CAS_A101_001")
                .seatNumber(1)
                .build());
        ExamSession savedSession = examSessionRepository.save(session);

        NotificationDispatchLog failedLog = notificationDispatchLogRepository.saveAndFlush(
                NotificationDispatchLog.builder()
                        .scheduleId(schedule.getId())
                        .sessionId(savedSession.getId())
                        .notificationType("REMINDER_24H")
                        .examLabel("Failed Reminder")
                        .recipient("sv_fail_cas_01@student.qnu.edu.vn")
                        .recipientRole("STUDENT")
                        .subject("[ESS] Nhắc lịch thi")
                        .body("Failed body")
                        .status("FAILED")
                        .retryCount(3)
                        .errorMessage("Temporary SMTP outage")
                        .dispatchedAt(referenceNow.minusMinutes(5))
                        .updatedAt(referenceNow.minusMinutes(5))
                        .build()
        );

        try {
            AtomicInteger smtpDeliveries = new AtomicInteger();
            MailDeliveryClient countingClient = (to, subj, body) -> smtpDeliveries.incrementAndGet();

            EmailNotificationService nodeA = new EmailNotificationService();
            nodeA.setExamSessionRepository(examSessionRepository);
            nodeA.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeA.setTransactionManager(transactionManager);
            nodeA.setMailDeliveryClient(countingClient);
            nodeA.setRetryBackoffMs(0L);

            EmailNotificationService nodeB = new EmailNotificationService();
            nodeB.setExamSessionRepository(examSessionRepository);
            nodeB.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeB.setTransactionManager(transactionManager);
            nodeB.setMailDeliveryClient(countingClient);
            nodeB.setRetryBackoffMs(0L);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> f1 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeA.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                Future<Integer> f2 = pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return nodeB.scanAndSend24hReminders(referenceNow, schedule.getId());
                });
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();

                int totalSent = f1.get(15, TimeUnit.SECONDS) + f2.get(15, TimeUnit.SECONDS);
                assertEquals(1, totalSent, "FAILED reminder CAS retry must dispatch strictly once across nodes");
                assertEquals(1, smtpDeliveries.get());
                String finalStatus = jdbcTemplate.queryForObject(
                        "SELECT status FROM notification_dispatch_logs WHERE id = ?", String.class, failedLog.getId());
                assertEquals("SENT", finalStatus);
            } finally {
                pool.shutdownNow();
            }
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    private String buildTempDatabaseUrl(String tempSchema) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            String baseUrl = conn.getMetaData().getURL();
            int queryIdx = baseUrl.indexOf('?');
            String pathPart = queryIdx >= 0 ? baseUrl.substring(0, queryIdx) : baseUrl;
            String queryPart = queryIdx >= 0 ? baseUrl.substring(queryIdx) : "";
            int lastSlash = pathPart.lastIndexOf('/');
            return pathPart.substring(0, lastSlash + 1) + tempSchema + queryPart;
        }
    }

    private boolean awaitDataLockWaitOnExamSchedules(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            Integer waits = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM performance_schema.data_lock_waits w "
                            + "JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID "
                            + "WHERE l.OBJECT_NAME = 'exam_schedules'",
                    Integer.class);
            if (waits != null && waits > 0) {
                return true;
            }
            Thread.sleep(30L);
        }
        return false;
    }

    @Test
    @DisplayName("[Review P1-#1] Two-transaction race: TX B waiting on schedule lock gets 403 after TX A publishes and both tables keep ORIGINAL SBD")
    void twoTransactionPublishRace_AutoSortBlockedOnLockWait_Returns403AndPreservesBothTables() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 5, 10);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2026")
                .status("APPROVED")
                .isLocked(false)
                .startDate(examDate)
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv("RACE_P1_01").fullName("Nguyễn Văn Lock")
                .classGroup("CNTT46A").sbd("ORIGINAL").seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);
        examRoomStudentRepository.saveAndFlush(ExamRoomStudent.builder()
                .examSessionId(savedSession.getId())
                .examScheduleId(schedule.getId())
                .mssv("RACE_P1_01")
                .fullName("Nguyễn Văn Lock")
                .classGroup("CNTT46A")
                .seatNumber(1)
                .sbdCode("ORIGINAL")
                .build());

        try {
            CountDownLatch txALocked = new CountDownLatch(1);
            CountDownLatch allowTxACommit = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Void> txA = pool.submit(() -> {
                    TransactionTemplate tx = new TransactionTemplate(transactionManager);
                    tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    tx.executeWithoutResult(status -> {
                        jdbcTemplate.queryForList("SELECT id FROM exam_schedules WHERE id = ? FOR UPDATE", schedule.getId());
                        txALocked.countDown();
                        try {
                            assertTrue(allowTxACommit.await(10, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        jdbcTemplate.update(
                                "UPDATE exam_schedules SET status = 'PUBLISHED', is_locked = 1 WHERE id = ?",
                                schedule.getId());
                    });
                    return null;
                });

                assertTrue(txALocked.await(5, TimeUnit.SECONDS));

                Future<Throwable> txB = pool.submit(() -> {
                    try {
                        seatingRollCallService.autoSortAndGenerateSbd(savedSession.getId());
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });

                assertTrue(awaitDataLockWaitOnExamSchedules(5000),
                        "TX B must block on exam_schedules row lock in performance_schema.data_lock_waits");
                allowTxACommit.countDown();

                txA.get(15, TimeUnit.SECONDS);
                Throwable txBError = txB.get(15, TimeUnit.SECONDS);

                assertInstanceOf(BusinessException.class, txBError,
                        "TX B must fail with BusinessException(403) once TX A publishes");
                assertEquals(403, ((BusinessException) txBError).getCode());

                String regSbd = jdbcTemplate.queryForObject(
                        "SELECT sbd FROM student_registrations WHERE exam_session_id = ?",
                        String.class, savedSession.getId());
                String roomSbd = jdbcTemplate.queryForObject(
                        "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?",
                        String.class, savedSession.getId());
                assertEquals("ORIGINAL", regSbd, "student_registrations must preserve ORIGINAL SBD");
                assertEquals("ORIGINAL", roomSbd, "exam_room_students must preserve ORIGINAL SBD");
            } finally {
                allowTxACommit.countDown();
                pool.shutdownNow();
            }
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", savedSession.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#1] Two-transaction race: exportRollCallExcel with missing SBD does not overwrite SBD after TX A publishes")
    void twoTransactionPublishRace_ExportMissingSbd_DoesNotMutatePublishedSchedule() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 5, 11);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2026")
                .status("APPROVED")
                .isLocked(false)
                .startDate(examDate)
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv("RACE_EXP_01").fullName("Trần Thị Export")
                .classGroup("CNTT46A").sbd(null).seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            CountDownLatch txALocked = new CountDownLatch(1);
            CountDownLatch allowTxACommit = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Void> txA = pool.submit(() -> {
                    TransactionTemplate tx = new TransactionTemplate(transactionManager);
                    tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    tx.executeWithoutResult(status -> {
                        jdbcTemplate.queryForList("SELECT id FROM exam_schedules WHERE id = ? FOR UPDATE", schedule.getId());
                        txALocked.countDown();
                        try {
                            assertTrue(allowTxACommit.await(10, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(e);
                        }
                        jdbcTemplate.update(
                                "UPDATE student_registrations SET sbd = 'ORIGINAL' WHERE exam_session_id = ?",
                                savedSession.getId());
                        jdbcTemplate.update(
                                "UPDATE exam_schedules SET status = 'PUBLISHED', is_locked = 1 WHERE id = ?",
                                schedule.getId());
                    });
                    return null;
                });

                assertTrue(txALocked.await(5, TimeUnit.SECONDS));

                Future<byte[]> txB = pool.submit(() -> seatingRollCallService.exportRollCallExcel(savedSession.getId()));

                assertTrue(awaitDataLockWaitOnExamSchedules(5000),
                        "Export with missing SBD must wait on exam_schedules lock before mutating");
                allowTxACommit.countDown();

                txA.get(15, TimeUnit.SECONDS);
                byte[] excel = txB.get(15, TimeUnit.SECONDS);
                assertNotNull(excel);
                assertTrue(excel.length > 0);

                String regSbd = jdbcTemplate.queryForObject(
                        "SELECT sbd FROM student_registrations WHERE exam_session_id = ?",
                        String.class, savedSession.getId());
                assertEquals("ORIGINAL", regSbd, "Published SBD must not be overwritten by concurrent export");
                try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
                    String exportedSbd = null;
                    for (var row : workbook.getSheetAt(0)) {
                        var mssv = row.getCell(1);
                        if (mssv != null && mssv.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                                && "RACE_EXP_01".equals(mssv.getStringCellValue())) {
                            exportedSbd = row.getCell(2).getStringCellValue();
                            break;
                        }
                    }
                    assertEquals("ORIGINAL", exportedSbd,
                            "Export waiting for publish must display the committed SBD, not a stale fallback");
                }
                assertEquals(0, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'ASSIGN_EXPORT_SBD' AND target_entity = ?",
                        Integer.class, "ExamSchedule#" + schedule.getId()),
                        "Published attendance export must not audit a phantom seating mutation");
            } finally {
                allowTxACommit.countDown();
                pool.shutdownNow();
            }
        } finally {
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#2] Publish email outbox persists PENDING inside publish tx (visible mid-SMTP), rolls back cleanly, and recovers after crash")
    void publishEmailOutbox_PersistedInsideTransaction_VisibleBeforeSmtpAndRollsBackAtomically() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2027, 5, 15);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("OUTBOX_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .isLocked(true)
                .startDate(examDate)
                .endDate(examDate.plusDays(2))
                .build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>())
                .registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv("OUTBOX_SV_01").fullName("Lê Outbox")
                .classGroup("CNTT46A").sbd("OUTBOX_001").seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            CountDownLatch smtpStarted = new CountDownLatch(1);
            CountDownLatch allowSmtpFinish = new CountDownLatch(1);
            AtomicInteger smtpCalls = new AtomicInteger();

            emailNotificationService.setRetryBackoffMs(0L);
            emailNotificationService.setMailDeliveryClient((to, subj, body) -> {
                smtpCalls.incrementAndGet();
                smtpStarted.countDown();
                try {
                    allowSmtpFinish.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            // 1) Rollback must leave 0 DB rows and 0 SMTP sends
            TransactionTemplate rollbackTx = new TransactionTemplate(transactionManager);
            rollbackTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            rollbackTx.executeWithoutResult(status -> {
                emailNotificationService.sendPublicationNotification(schedule.getId());
                status.setRollbackOnly();
            });
            Integer countAfterRollback = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id = ?",
                    Integer.class, schedule.getId());
            assertEquals(0, countAfterRollback, "Rolled-back publish tx must leave 0 outbox rows");
            assertEquals(0, smtpCalls.get(), "Rolled-back publish tx must not invoke SMTP");

            // 2) Committed tx must have PENDING row visible from separate connection BEFORE SMTP finishes
            TransactionTemplate commitTx = new TransactionTemplate(transactionManager);
            commitTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            commitTx.executeWithoutResult(status -> emailNotificationService.sendPublicationNotification(schedule.getId()));

            assertTrue(smtpStarted.await(5, TimeUnit.SECONDS), "Async worker must start SMTP after commit");
            Integer pendingCountMidSmtp = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id = ? AND status = 'PENDING'",
                    Integer.class, schedule.getId());
            assertEquals(1, pendingCountMidSmtp,
                    "Outbox PENDING row must already exist in DB while SMTP is still in flight");

            allowSmtpFinish.countDown();
            emailNotificationService.getLastAsyncDispatch().get(10, TimeUnit.SECONDS);

            Integer sentCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id = ? AND status = 'SENT'",
                    Integer.class, schedule.getId());
            assertEquals(1, sentCount);

            // 3) Crash / restart recovery picks up orphaned PENDING row via periodic sweep
            NotificationDispatchLog orphan = notificationDispatchLogRepository.saveAndFlush(
                    NotificationDispatchLog.builder()
                            .scheduleId(schedule.getId())
                            .notificationType("PUBLISH")
                            .recipient("orphan_outbox@student.qnu.edu.vn")
                            .recipientRole("STUDENT")
                            .subject("[ESS] Thông báo lịch thi #" + schedule.getId())
                            .body("Orphaned publish email")
                            .status("PENDING")
                            .retryCount(0)
                            .dispatchedAt(LocalDateTime.now().minusMinutes(5))
                            .updatedAt(LocalDateTime.now().minusMinutes(5))
                            .build());
            jdbcTemplate.update("UPDATE notification_dispatch_logs SET updated_at = ? WHERE id = ?",
                    java.sql.Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)), orphan.getId());

            emailNotificationService.setMailDeliveryClient((to, subj, body) -> smtpCalls.incrementAndGet());
            int recovered = emailNotificationService.recoverStalePendingPublishEmails(LocalDateTime.now());
            assertEquals(1, recovered);
            String recoveredStatus = jdbcTemplate.queryForObject(
                    "SELECT status FROM notification_dispatch_logs WHERE id = ?", String.class, orphan.getId());
            assertEquals("SENT", recoveredStatus);
        } finally {
            emailNotificationService.setMailDeliveryClient(defaultMailDeliveryClient);
            emailNotificationService.setPendingLeaseTimeout(EmailNotificationService.DEFAULT_PENDING_LEASE_TIMEOUT);
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    private String uniqueTempSchemaName(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static final class MutableClock extends java.time.Clock {
        private final java.util.concurrent.atomic.AtomicReference<java.time.Instant> current;
        private final java.time.ZoneId zone;

        MutableClock(LocalDateTime initial, java.time.ZoneId zone) {
            this.zone = zone;
            this.current = new java.util.concurrent.atomic.AtomicReference<>(initial.atZone(zone).toInstant());
        }

        void set(LocalDateTime value) {
            current.set(value.atZone(zone).toInstant());
        }

        @Override
        public java.time.ZoneId getZone() {
            return zone;
        }

        @Override
        public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public java.time.Instant instant() {
            return current.get();
        }
    }

    @Test
    @DisplayName("[Review P1-#3] V23 Flyway upgrade reclassifies legacy REMINDER_24H rows, maps unambiguous session_id, and isolates from publish retry")
    void v23Migration_ReclassifiesLegacyRemindersAndIsolatesFromPublishRetry() throws Exception {
        String tempSchema = uniqueTempSchemaName("ess_v23_legacy");
        boolean created = false;
        try {
            jdbcTemplate.execute("CREATE DATABASE " + tempSchema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            created = true;
            String tempUrl = buildTempDatabaseUrl(tempSchema);
            DriverManagerDataSource tempDs = new DriverManagerDataSource(tempUrl, datasourceUsername, datasourcePassword);
            JdbcTemplate tempJdbc = new JdbcTemplate(tempDs);

            Flyway.configure()
                    .dataSource(tempDs)
                    .locations("classpath:db/migration")
                    .target("26")
                    .load()
                    .migrate();

            tempJdbc.update("INSERT INTO exam_schedules (academic_term, status, is_locked, start_date, end_date) VALUES ('V23_TEST', 'PUBLISHED', 1, '2027-06-01', '2027-06-05')");
            Long schedId = tempJdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term = 'V23_TEST'", Long.class);
            Long roomId = tempJdbc.queryForObject("SELECT id FROM rooms LIMIT 1", Long.class);
            String roomCode = tempJdbc.queryForObject("SELECT room_code FROM rooms WHERE id = ?", String.class, roomId);
            Long subjectId = tempJdbc.queryForObject("SELECT id FROM subjects LIMIT 1", Long.class);
            String subjectName = tempJdbc.queryForObject("SELECT subject_name FROM subjects WHERE id = ?", String.class, subjectId);

            tempJdbc.update("INSERT INTO exam_sessions (exam_schedule_id, subject_id, room_id, exam_date, time_slot, duration_minutes, status) "
                    + "VALUES (?, ?, ?, '2027-06-02', 1, 90, 'SCHEDULED')", schedId, subjectId, roomId);
            Long sessionId = tempJdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id = ?", Long.class, schedId);

            String exactLegacyLabel = subjectName + " • 2027-06-02 • Ca 1 • Phòng " + roomCode;
            tempJdbc.update("INSERT INTO notification_dispatch_logs (schedule_id, recipient, recipient_role, subject, status, error_message) VALUES "
                    + "(?, 'legacy_sv@student.qnu.edu.vn', 'REMINDER_24H_STUDENT', 'Legacy Unmapped Label', 'FAILED', 'SMTP timeout'), "
                    + "(?, 'legacy_gv@qnu.edu.vn', 'REMINDER_24H_INVIGILATOR', ?, 'SENT', NULL), "
                    + "(?, 'pub_sv@student.qnu.edu.vn', 'STUDENT', '[ESS] Thông báo lịch thi chính thức', 'FAILED', 'Network error')",
                    schedId, schedId, exactLegacyLabel, schedId);

            Flyway.configure()
                    .dataSource(tempDs)
                    .locations("classpath:db/migration")
                    .target("27")
                    .load()
                    .migrate();

            Map<String, Object> failedRem = tempJdbc.queryForMap(
                    "SELECT notification_type, recipient_role, session_id, exam_label FROM notification_dispatch_logs WHERE recipient = 'legacy_sv@student.qnu.edu.vn'");
            assertEquals("REMINDER_24H", failedRem.get("notification_type"));
            assertEquals("STUDENT", failedRem.get("recipient_role"));
            assertNull(failedRem.get("session_id"), "Unmappable legacy reminder must keep session_id NULL");
            assertEquals("Legacy Unmapped Label", failedRem.get("exam_label"));

            Map<String, Object> sentRem = tempJdbc.queryForMap(
                    "SELECT notification_type, recipient_role, session_id, exam_label FROM notification_dispatch_logs WHERE recipient = 'legacy_gv@qnu.edu.vn'");
            assertEquals("REMINDER_24H", sentRem.get("notification_type"));
            assertEquals("INVIGILATOR", sentRem.get("recipient_role"));
            assertEquals(sessionId, ((Number) sentRem.get("session_id")).longValue(),
                    "Unambiguously matched legacy reminder must backfill session_id");

            Map<String, Object> pubRow = tempJdbc.queryForMap(
                    "SELECT notification_type, recipient_role, session_id FROM notification_dispatch_logs WHERE recipient = 'pub_sv@student.qnu.edu.vn'");
            assertEquals("PUBLISH", pubRow.get("notification_type"));
            assertEquals("STUDENT", pubRow.get("recipient_role"));
            assertNull(pubRow.get("session_id"));

            // Verify on main DB that migrated REMINDER_24H(FAILED, session_id=NULL) is NEVER retried by retryFailedPublishEmails()
            NotificationDispatchLog legacyUnmappedFailed = notificationDispatchLogRepository.saveAndFlush(
                    NotificationDispatchLog.builder()
                            .scheduleId(999991L)
                            .sessionId(null)
                            .notificationType("REMINDER_24H")
                            .examLabel("Legacy Unmapped Reminder")
                            .recipient("isolated_rem@student.qnu.edu.vn")
                            .recipientRole("STUDENT")
                            .subject("Legacy Unmapped Reminder")
                            .status("FAILED")
                            .retryCount(1)
                            .dispatchedAt(LocalDateTime.now().minusMinutes(5))
                            .updatedAt(LocalDateTime.now().minusMinutes(5))
                            .build());
            try {
                AtomicInteger publishRetries = new AtomicInteger();
                EmailNotificationService isolatedService = new EmailNotificationService();
                isolatedService.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
                isolatedService.setMailDeliveryClient((to, subj, body) -> {
                    if ("isolated_rem@student.qnu.edu.vn".equals(to)) {
                        publishRetries.incrementAndGet();
                    }
                });
                isolatedService.setRetryBackoffMs(0L);
                isolatedService.retryFailedPublishEmails();

                assertEquals(0, publishRetries.get(),
                        "retryFailedPublishEmails must never resend legacy REMINDER_24H rows as publish emails");
                Reminder24hSummaryDTO summary = isolatedService.getReminder24hSummary();
                assertTrue(summary.getHistory().stream().anyMatch(h -> "isolated_rem@student.qnu.edu.vn".equals(h.getRecipientEmail())),
                        "Legacy REMINDER_24H row must appear in reminder history");
            } finally {
                jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE id = ?", legacyUnmappedFailed.getId());
            }
        } finally {
            if (created) {
                jdbcTemplate.execute("DROP DATABASE IF EXISTS " + tempSchema);
            }
        }
    }

    @Test
    @DisplayName("[Review P1-#4] V24 reconciles DRAFT duplicates across BOTH tables (matching preview & portal) and aborts on PUBLISHED duplicates")
    void v24Migration_SyncsDraftAcrossBothTables_AndAbortsOnPublishedDuplicate() throws Exception {
        String draftSchema = uniqueTempSchemaName("ess_v24_draft");
        String pubSchema = uniqueTempSchemaName("ess_v24_pub");
        boolean draftCreated = false;
        boolean pubCreated = false;
        try {
            jdbcTemplate.execute("CREATE DATABASE " + draftSchema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            draftCreated = true;
            jdbcTemplate.execute("CREATE DATABASE " + pubSchema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            pubCreated = true;
            // Part A: DRAFT upgrade reconciles exam_room_students AND student_registrations identically
            DriverManagerDataSource draftDs = new DriverManagerDataSource(
                    buildTempDatabaseUrl(draftSchema), datasourceUsername, datasourcePassword);
            JdbcTemplate draftJdbc = new JdbcTemplate(draftDs);
            Flyway.configure().dataSource(draftDs).locations("classpath:db/migration").target("27").load().migrate();

            draftJdbc.update("INSERT INTO exam_schedules (academic_term, status, is_locked, start_date, end_date) VALUES ('V24_DRAFT', 'DRAFT', 0, '2027-07-01', '2027-07-05')");
            Long draftSchedId = draftJdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term = 'V24_DRAFT'", Long.class);
            Long roomId = draftJdbc.queryForObject("SELECT id FROM rooms LIMIT 1", Long.class);
            Long subjectId = draftJdbc.queryForObject("SELECT id FROM subjects LIMIT 1", Long.class);

            draftJdbc.update("INSERT INTO exam_sessions (exam_schedule_id, subject_id, room_id, exam_date, time_slot, duration_minutes, status) VALUES (?, ?, ?, '2027-07-01', 1, 90, 'SCHEDULED')", draftSchedId, subjectId, roomId);
            Long s1Id = draftJdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id = ? AND time_slot = 1", Long.class, draftSchedId);
            draftJdbc.update("INSERT INTO exam_sessions (exam_schedule_id, subject_id, room_id, exam_date, time_slot, duration_minutes, status) VALUES (?, ?, ?, '2027-07-01', 2, 90, 'SCHEDULED')", draftSchedId, subjectId, roomId);
            Long s2Id = draftJdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id = ? AND time_slot = 2", Long.class, draftSchedId);

            draftJdbc.update("INSERT INTO student_registrations (exam_session_id, mssv, full_name, class_group, sbd, seat_number) VALUES "
                    + "(?, 'V24_SV1', 'Nguyễn Văn An', 'CNTT46A', 'A101-001', 1), "
                    + "(?, 'V24_SV2', 'Trần Thị Bình', 'CNTT46A', 'A101-001', 1)", s1Id, s2Id);
            draftJdbc.update("INSERT INTO exam_room_students (exam_session_id, mssv, full_name, class_group, seat_number, sbd_code) VALUES "
                    + "(?, 'V24_SV1', 'Nguyễn Văn An', 'CNTT46A', 1, 'A101-001'), "
                    + "(?, 'V24_SV2', 'Trần Thị Bình', 'CNTT46A', 1, 'A101-001')", s1Id, s2Id);

            Flyway.configure().dataSource(draftDs).locations("classpath:db/migration").target("28").load().migrate();

            String s1RoomSbd = draftJdbc.queryForObject("SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s1Id);
            String s1RegSbd = draftJdbc.queryForObject("SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1Id);
            String s2RoomSbd = draftJdbc.queryForObject("SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s2Id);
            String s2RegSbd = draftJdbc.queryForObject("SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2Id);

            assertEquals("A101-001", s1RoomSbd);
            assertEquals("A101-001", s1RegSbd);
            assertNotEquals("A101-001", s2RoomSbd);
            assertEquals(s2RoomSbd, s2RegSbd, "V24 must synchronize reconciled SBD identically into student_registrations");

            assertThrows(DataIntegrityViolationException.class, () ->
                    draftJdbc.update(
                            "INSERT INTO student_registrations (exam_session_id, mssv, full_name, class_group, sbd, seat_number) "
                                    + "VALUES (?, 'V24_DUP_REG', 'Blocked', 'CNTT46A', 'A101-001', 9)",
                            s2Id),
                    "V24 uk_student_reg_schedule_sbd must reject duplicate SBD in student_registrations after upgrade");

            // Part B: Verify previewSessionStudents and StudentPortalService return the exact same reconciled SBD
            Room mainRoom = roomRepository.findAll().get(0);
            Subject mainSubject = subjectRepository.findAll().get(0);
            ExamSchedule portalSched = examScheduleRepository.save(ExamSchedule.builder()
                    .academicTerm("V24_PORTAL_" + System.currentTimeMillis())
                    .status("PUBLISHED").isLocked(true)
                    .startDate(LocalDate.of(2027, 7, 1)).endDate(LocalDate.of(2027, 7, 5)).build());
            ExamSession portalSession = ExamSession.builder()
                    .examSchedule(portalSched).room(mainRoom).subject(mainSubject)
                    .examDate(LocalDate.of(2027, 7, 2)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                    .registrations(new ArrayList<>()).build();
            String mssvPortal = "V24_PORTAL_" + (System.currentTimeMillis() % 100000);
            portalSession.getRegistrations().add(StudentRegistration.builder()
                    .examSession(portalSession).mssv(mssvPortal).fullName("Trần Thị Bình")
                    .classGroup("CNTT46A").sbd(s2RegSbd).seatNumber(1).build());
            ExamSession savedPortalSession = examSessionRepository.save(portalSession);
            examRoomStudentRepository.saveAndFlush(ExamRoomStudent.builder()
                    .examSessionId(savedPortalSession.getId()).examScheduleId(portalSched.getId())
                    .mssv(mssvPortal).fullName("Trần Thị Bình").classGroup("CNTT46A")
                    .seatNumber(1).sbdCode(s2RoomSbd).build());
            try {
                List<SeatingCandidateDTO> preview = seatingRollCallService.previewSessionStudents(savedPortalSession.getId());
                List<StudentPersonalExamDTO> portalExams = studentPortalService.getMyExamSchedule(mssvPortal);
                assertEquals(1, preview.size());
                assertEquals(1, portalExams.size());
                assertEquals(s2RoomSbd, preview.get(0).getSbd());
                assertEquals(s2RegSbd, portalExams.get(0).getSbd());
                assertEquals(preview.get(0).getSbd(), portalExams.get(0).getSbd());
            } finally {
                jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", savedPortalSession.getId());
                examSessionRepository.deleteById(savedPortalSession.getId());
                examScheduleRepository.deleteById(portalSched.getId());
            }

            // Part C: PUBLISHED duplicate must abort V24 with explicit conflict report and NEVER mutate published SBDs
            DriverManagerDataSource pubDs = new DriverManagerDataSource(
                    buildTempDatabaseUrl(pubSchema), datasourceUsername, datasourcePassword);
            JdbcTemplate pubJdbc = new JdbcTemplate(pubDs);
            Flyway.configure().dataSource(pubDs).locations("classpath:db/migration").target("27").load().migrate();

            pubJdbc.update("INSERT INTO exam_schedules (academic_term, status, is_locked, start_date, end_date) VALUES ('V24_PUB', 'PUBLISHED', 1, '2027-08-01', '2027-08-05')");
            Long pubSchedId = pubJdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term = 'V24_PUB'", Long.class);
            Long pubRoomId = pubJdbc.queryForObject("SELECT id FROM rooms LIMIT 1", Long.class);
            Long pubSubjectId = pubJdbc.queryForObject("SELECT id FROM subjects LIMIT 1", Long.class);

            pubJdbc.update("INSERT INTO exam_sessions (exam_schedule_id, subject_id, room_id, exam_date, time_slot, duration_minutes, status) VALUES (?, ?, ?, '2027-08-01', 1, 90, 'SCHEDULED')", pubSchedId, pubSubjectId, pubRoomId);
            Long ps1 = pubJdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id = ? AND time_slot = 1", Long.class, pubSchedId);
            pubJdbc.update("INSERT INTO exam_sessions (exam_schedule_id, subject_id, room_id, exam_date, time_slot, duration_minutes, status) VALUES (?, ?, ?, '2027-08-01', 2, 90, 'SCHEDULED')", pubSchedId, pubSubjectId, pubRoomId);
            Long ps2 = pubJdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id = ? AND time_slot = 2", Long.class, pubSchedId);

            pubJdbc.update("INSERT INTO student_registrations (exam_session_id, mssv, full_name, class_group, sbd, seat_number) VALUES "
                    + "(?, 'PUB_SV1', 'An', 'CNTT46A', 'A101-001', 1), "
                    + "(?, 'PUB_SV2', 'Bình', 'CNTT46A', 'A101-001', 1)", ps1, ps2);
            pubJdbc.update("INSERT INTO exam_room_students (exam_session_id, mssv, full_name, class_group, seat_number, sbd_code) VALUES "
                    + "(?, 'PUB_SV1', 'An', 'CNTT46A', 1, 'A101-001'), "
                    + "(?, 'PUB_SV2', 'Bình', 'CNTT46A', 1, 'A101-001')", ps1, ps2);

            FlywayException flywayEx = assertThrows(FlywayException.class, () ->
                    Flyway.configure().dataSource(pubDs).locations("classpath:db/migration").target("28").load().migrate());
            assertTrue(flywayEx.getMessage().contains("V28 blocked published SBD conflicts")
                            || (flywayEx.getCause() != null && flywayEx.getCause().getMessage().contains("V28 blocked published SBD conflicts")),
                    "V28 must clearly report published SBD conflict instead of silently mutating, got: " + flywayEx.getMessage());

            assertEquals("A101-001", pubJdbc.queryForObject("SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, ps2));
            assertEquals("A101-001", pubJdbc.queryForObject("SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, ps2));
        } finally {
            if (draftCreated) {
                jdbcTemplate.execute("DROP DATABASE IF EXISTS " + draftSchema);
            }
            if (pubCreated) {
                jdbcTemplate.execute("DROP DATABASE IF EXISTS " + pubSchema);
            }
        }
    }

    @Test
    @DisplayName("[Review P2-#5] 255-char subject name sends and persists 24h reminder without MySQL 1406 truncation error")
    void reminder24h_With255CharSubjectName_SendsAndPersistsWithoutMysql1406() {
        Room room = roomRepository.findAll().get(0);
        String uniqueCode = "L255_" + (System.currentTimeMillis() % 100000);
        Subject longSubject = subjectRepository.save(Subject.builder()
                .subjectCode(uniqueCode)
                .subjectName("M".repeat(255))
                .defaultDuration(90)
                .examFormat("THEORY")
                .faculty("CNTT")
                .build());
        LocalDate examDate = LocalDate.of(2027, 9, 10);
        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("LONG_SUBJ_" + System.currentTimeMillis())
                .status("PUBLISHED").isLocked(true)
                .startDate(examDate.minusDays(1)).endDate(examDate.plusDays(2)).build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(room).subject(longSubject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv("SV_LONG_255").fullName("Nguyễn Văn Dài")
                .classGroup("CNTT46A").sbd("L255_001").seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            AtomicInteger smtpSent = new AtomicInteger();
            EmailNotificationService node = new EmailNotificationService();
            node.setExamSessionRepository(examSessionRepository);
            node.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            node.setTransactionManager(transactionManager);
            node.setMailDeliveryClient((to, subj, body) -> smtpSent.incrementAndGet());
            node.setRetryBackoffMs(0L);

            int sent = node.scanAndSend24hReminders(LocalDateTime.of(2027, 9, 9, 7, 0), schedule.getId());
            assertEquals(1, sent, "255-char subject name must send reminder cleanly on MySQL 8.0");
            assertEquals(1, smtpSent.get());

            Map<String, Object> savedLog = jdbcTemplate.queryForMap(
                    "SELECT status, CHAR_LENGTH(exam_label) AS label_len, CHAR_LENGTH(subject) AS subj_len "
                            + "FROM notification_dispatch_logs WHERE schedule_id = ?",
                    schedule.getId());
            assertEquals("SENT", savedLog.get("status"));
            assertTrue(((Number) savedLog.get("label_len")).intValue() > 255);
            assertTrue(((Number) savedLog.get("subj_len")).intValue() > 255);
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
            subjectRepository.deleteById(longSubject.getId());
        }
    }

    @Test
    @DisplayName("[Review P2-#6] 45-char and 50-char room codes persist unique SBDs <= 50 chars across both tables without MySQL 1406")
    void sbdGeneration_With45And50CharRoomCodes_PersistsBothTablesWithoutMysql1406OrCollision() {
        Subject subject = subjectRepository.findAll().get(0);
        Room room45 = roomRepository.save(Room.builder()
                .roomCode("Z".repeat(45)).building("Z").capacity(30).roomType("THEORY").isActive(true).build());
        Room room50A = roomRepository.save(Room.builder()
                .roomCode("Z".repeat(49) + "1").building("Z").capacity(30).roomType("THEORY").isActive(true).build());
        Room room50B = roomRepository.save(Room.builder()
                .roomCode("Z".repeat(49) + "2").building("Z").capacity(30).roomType("THEORY").isActive(true).build());

        LocalDate examDate = LocalDate.of(2027, 10, 1);
        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2026").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());

        ExamSession s45 = ExamSession.builder().examSchedule(schedule).room(room45).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s45.getRegistrations().add(StudentRegistration.builder().examSession(s45)
                .mssv("LONG_RM_45").fullName("An 45").classGroup("CNTT46A").build());
        s45 = examSessionRepository.save(s45);

        ExamSession s50A = ExamSession.builder().examSchedule(schedule).room(room50A).subject(subject)
                .examDate(examDate).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s50A.getRegistrations().add(StudentRegistration.builder().examSession(s50A)
                .mssv("LONG_RM_50A").fullName("Bình 50A").classGroup("CNTT46A").build());
        s50A = examSessionRepository.save(s50A);

        ExamSession s50B = ExamSession.builder().examSchedule(schedule).room(room50B).subject(subject)
                .examDate(examDate).timeSlot(3).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s50B.getRegistrations().add(StudentRegistration.builder().examSession(s50B)
                .mssv("LONG_RM_50B").fullName("Cường 50B").classGroup("CNTT46A").build());
        s50B = examSessionRepository.save(s50B);

        try {
            List<SeatingCandidateDTO> r45 = seatingRollCallService.autoSortAndGenerateSbd(s45.getId());
            List<SeatingCandidateDTO> r50A = seatingRollCallService.autoSortAndGenerateSbd(s50A.getId());
            List<SeatingCandidateDTO> r50B = seatingRollCallService.autoSortAndGenerateSbd(s50B.getId());

            String sbd45 = r45.get(0).getSbd();
            String sbd50A = r50A.get(0).getSbd();
            String sbd50B = r50B.get(0).getSbd();

            assertTrue(sbd45.length() <= 50, "45-char room SBD must be <= 50 chars: " + sbd45);
            assertTrue(sbd50A.length() <= 50, "50-char room A SBD must be <= 50 chars: " + sbd50A);
            assertTrue(sbd50B.length() <= 50, "50-char room B SBD must be <= 50 chars: " + sbd50B);
            assertEquals(3, Set.of(sbd45, sbd50A, sbd50B).size(), "Long room codes must produce 3 distinct SBDs");

            assertEquals(sbd50A, jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s50A.getId()));
            assertEquals(sbd50A, jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s50A.getId()));
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?, ?)",
                    s45.getId(), s50A.getId(), s50B.getId());
            examSessionRepository.deleteById(s45.getId());
            examSessionRepository.deleteById(s50A.getId());
            examSessionRepository.deleteById(s50B.getId());
            examScheduleRepository.deleteById(schedule.getId());
            roomRepository.deleteById(room45.getId());
            roomRepository.deleteById(room50A.getId());
            roomRepository.deleteById(room50B.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-ESS-66] ensureUniqueSbdsBeforeLock preserves later session SBD and succeeds under MySQL V24 uk_student_reg_schedule_sbd")
    void ensureUniqueSbdsBeforeLock_WhenLaterSessionSeededFirst_SucceedsWithoutUniqueCollisionOnMysql() {
        Room room = roomRepository.save(Room.builder()
                .roomCode("A1101").building("A").capacity(40).roomType("THEORY").isActive(true).build());
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2028, 6, 10);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK2 2028").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());

        ExamSession s1 = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s1.getRegistrations().add(StudentRegistration.builder().examSession(s1)
                .mssv("P1_S1_01").fullName("Nguyễn Văn An").classGroup("CNTT46A").sbd(null).build());
        s1 = examSessionRepository.save(s1);

        ExamSession s2 = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s2.getRegistrations().add(StudentRegistration.builder().examSession(s2)
                .mssv("P1_S2_01").fullName("Trần Thị Bình").classGroup("CNTT46A").sbd(null).build());
        s2 = examSessionRepository.save(s2);

        try {
            // Assign SBD to LATER session first while DRAFT -> gets HK228_A1101_001
            List<SeatingCandidateDTO> s2Result = seatingRollCallService.autoSortAndGenerateSbd(s2.getId());
            assertEquals("HK228_A1101_001", s2Result.get(0).getSbd());

            // Move to APPROVED before publish preparation
            schedule.setStatus("APPROVED");
            examScheduleRepository.saveAndFlush(schedule);

            // Now call publish preparation while session 1 is still blank -> must NOT collide on uk_student_reg_schedule_sbd
            assertDoesNotThrow(() -> seatingRollCallService.ensureUniqueSbdsBeforeLock(schedule.getId()));

            String s2RegSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            String s1RegSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s1.getId());
            String s2RoomSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s2.getId());
            String s1RoomSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s1.getId());

            assertEquals("HK228_A1101_001", s2RegSbd, "Later session SBD must remain unchanged");
            assertEquals("HK228_A1101_001", s2RoomSbd);
            assertEquals("HK228_A1101_002", s1RegSbd, "Earlier blank session must take next available SBD 002");
            assertEquals("HK228_A1101_002", s1RoomSbd);
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)", s1.getId(), s2.getId());
            examSessionRepository.deleteById(s1.getId());
            examSessionRepository.deleteById(s2.getId());
            examScheduleRepository.deleteById(schedule.getId());
            roomRepository.deleteById(room.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-ESS-55] Slow 2-recipient publish batch + sweep after 3 minutes sends each recipient strictly once (total 2 SMTP calls)")
    void slowPublishBatch_WithMidFlightSweepAfter3Minutes_DeliversEachRecipientStrictlyOnce() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2028, 7, 15);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("SLOW_BATCH_" + System.currentTimeMillis())
                .status("PUBLISHED").isLocked(true)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());
        ExamSession session = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv("SLOW_SV_01").fullName("Nguyễn Một").classGroup("CNTT46A").sbd("SB_001").seatNumber(1).build());
        session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv("SLOW_SV_02").fullName("Trần Hai").classGroup("CNTT46A").sbd("SB_002").seatNumber(2).build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            CountDownLatch firstSmtpEntered = new CountDownLatch(1);
            CountDownLatch releaseFirstSmtp = new CountDownLatch(1);
            ConcurrentHashMap<String, AtomicInteger> sendsPerRecipient = new ConcurrentHashMap<>();
            AtomicInteger totalSmtpCalls = new AtomicInteger();

            LocalDateTime t0 = LocalDateTime.of(2028, 7, 10, 9, 0);
            emailNotificationService.setClock(java.time.Clock.fixed(
                    t0.atZone(EmailNotificationService.DEFAULT_BUSINESS_ZONE).toInstant(),
                    EmailNotificationService.DEFAULT_BUSINESS_ZONE));
            emailNotificationService.setRetryBackoffMs(0L);
            emailNotificationService.setPendingLeaseTimeout(Duration.ofMinutes(2));
            emailNotificationService.setMailDeliveryClient((to, subj, body) -> {
                totalSmtpCalls.incrementAndGet();
                sendsPerRecipient.computeIfAbsent(to, k -> new AtomicInteger()).incrementAndGet();
                if ("slow_sv_01@student.qnu.edu.vn".equalsIgnoreCase(to)) {
                    firstSmtpEntered.countDown();
                    try {
                        releaseFirstSmtp.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });

            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> emailNotificationService.sendPublicationNotification(schedule.getId()));

            assertTrue(firstSmtpEntered.await(5, TimeUnit.SECONDS), "First recipient SMTP must be held in flight");

            // Simulate periodic sweep running 3 minutes later while recipient 1 is still held
            int reclaimed = emailNotificationService.recoverStalePendingPublishEmails(t0.plusMinutes(3));
            assertEquals(1, reclaimed, "Only unstarted recipient 2 should be reclaimed after 3 minutes");

            // Release recipient 1 so original batch finishes and advances to stale recipient 2 entry
            releaseFirstSmtp.countDown();
            emailNotificationService.getLastAsyncDispatch().get(10, TimeUnit.SECONDS);

            assertEquals(2, totalSmtpCalls.get(), "Total SMTP deliveries must be strictly 2 (zero duplicate for recipient 2)");
            assertEquals(1, sendsPerRecipient.getOrDefault("slow_sv_01@student.qnu.edu.vn", new AtomicInteger()).get());
            assertEquals(1, sendsPerRecipient.getOrDefault("slow_sv_02@student.qnu.edu.vn", new AtomicInteger()).get());

            Integer sentRows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id = ? AND status = 'SENT'",
                    Integer.class, schedule.getId());
            assertEquals(2, sentRows);
        } finally {
            emailNotificationService.setMailDeliveryClient(defaultMailDeliveryClient);
            emailNotificationService.setClock(java.time.Clock.system(EmailNotificationService.DEFAULT_BUSINESS_ZONE));
            emailNotificationService.setPendingLeaseTimeout(EmailNotificationService.DEFAULT_PENDING_LEASE_TIMEOUT);
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review P2-ESS-66] Exporting Excel on single-session HK1 2029 schedule before seating persists HK129_A1101_001")
    void exportExcelBeforeSeating_SingleSessionSchedule_PersistsStandardizedTermSbd() {
        Room room = roomRepository.save(Room.builder()
                .roomCode("A1102").building("A").capacity(40).roomType("THEORY").isActive(true).build());
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2029, 1, 20);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2029").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());
        ExamSession singleSession = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        singleSession.getRegistrations().add(StudentRegistration.builder().examSession(singleSession)
                .mssv("P2_EXP_01").fullName("Lê Thị Xuất").classGroup("CNTT46A").sbd(null).build());
        singleSession = examSessionRepository.save(singleSession);

        try {
            byte[] excel = seatingRollCallService.exportRollCallExcel(singleSession.getId());
            assertTrue(excel.length > 0);

            seatingRollCallService.exportRollCallExcel(singleSession.getId());
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'ASSIGN_EXPORT_SBD' AND target_entity = ?",
                    Integer.class, "ExamSchedule#" + schedule.getId()),
                    "Only the first export assigned missing SBDs; repeat export must not create another audit");

            seatingRollCallService.ensureUniqueSbdsBeforeLock(schedule.getId());

            String regSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, singleSession.getId());
            String roomSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, singleSession.getId());
            assertEquals("HK129_A1102_001", regSbd, "Single-session Excel export must persist term-prefixed FR-12 SBD");
            assertEquals("HK129_A1102_001", roomSbd);
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", singleSession.getId());
            examSessionRepository.deleteById(singleSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
            roomRepository.deleteById(room.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#1][ESS-66] Multi-room rebalance updates SBDs in ALL moved rooms so ZZ901 students get ZZ901 SBDs across both tables")
    void multiRoomRebalance_UpdatesSbdsForMovedStudentsInAllAffectedRooms() {
        Room roomA = roomRepository.findByRoomCode("A1.101")
                .orElseGet(() -> roomRepository.findAll().get(0));
        Room roomZ = roomRepository.save(Room.builder()
                .roomCode("ZZ901").building("Z").capacity(10).roomType("THEORY").isActive(true).build());
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2031, 3, 15);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK3 2031").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());

        ExamSession sA = ExamSession.builder().examSchedule(schedule).room(roomA).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        sA.getRegistrations().add(StudentRegistration.builder().examSession(sA)
                .mssv("REB_ZAN").fullName("Nguyễn Văn ZAN").classGroup("CNTT46A").build());
        sA.getRegistrations().add(StudentRegistration.builder().examSession(sA)
                .mssv("REB_ZUNG").fullName("Trần Thị ZUNG").classGroup("CNTT46A").build());
        sA = examSessionRepository.save(sA);

        ExamSession sZ = ExamSession.builder().examSchedule(schedule).room(roomZ).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        sZ.getRegistrations().add(StudentRegistration.builder().examSession(sZ)
                .mssv("REB_AN").fullName("Lê Thị AN").classGroup("CNTT46A").build());
        sZ.getRegistrations().add(StudentRegistration.builder().examSession(sZ)
                .mssv("REB_ANH").fullName("Phạm Minh ANH").classGroup("CNTT46A").build());
        sZ = examSessionRepository.save(sZ);

        try {
            seatingRollCallService.autoSortAndGenerateSbd(sA.getId());
            seatingRollCallService.autoSortAndGenerateSbd(sZ.getId());

            // Trigger rebalance via A1.101 -> AN, ANH move to A1.101; ZAN, ZUNG move to ZZ901
            seatingRollCallService.generateSeatingForScheduleRoom(schedule.getId(), roomA.getId());
            seatingRollCallService.ensureUniqueSbdsBeforeLock(schedule.getId());

            List<Map<String, Object>> regA = jdbcTemplate.queryForList(
                    "SELECT mssv, sbd, seat_number FROM student_registrations WHERE exam_session_id = ? ORDER BY seat_number",
                    sA.getId());
            List<Map<String, Object>> regZ = jdbcTemplate.queryForList(
                    "SELECT mssv, sbd, seat_number FROM student_registrations WHERE exam_session_id = ? ORDER BY seat_number",
                    sZ.getId());
            List<Map<String, Object>> ersZ = jdbcTemplate.queryForList(
                    "SELECT mssv, sbd_code, seat_number FROM exam_room_students WHERE exam_session_id = ? ORDER BY seat_number",
                    sZ.getId());

            assertEquals(2, regA.size());
            assertEquals(2, regZ.size());
            assertEquals(2, ersZ.size());

            assertEquals("REB_AN", regA.get(0).get("mssv"));
            assertEquals("HK331_A1101_001", regA.get(0).get("sbd"));
            assertEquals("REB_ANH", regA.get(1).get("mssv"));
            assertEquals("HK331_A1101_002", regA.get(1).get("sbd"));

            assertEquals("REB_ZAN", regZ.get(0).get("mssv"));
            assertEquals("HK331_ZZ901_001", regZ.get(0).get("sbd"),
                    "Moved student ZAN in ZZ901 must receive ZZ901 SBD, not stale A1101 SBD");
            assertEquals("REB_ZUNG", regZ.get(1).get("mssv"));
            assertEquals("HK331_ZZ901_002", regZ.get(1).get("sbd"),
                    "Moved student ZUNG in ZZ901 must receive ZZ901 SBD, not stale A1101 SBD");

            assertEquals(regZ.get(0).get("sbd"), ersZ.get(0).get("sbd_code"));
            assertEquals(regZ.get(1).get("sbd"), ersZ.get(1).get("sbd_code"));
            assertEquals(regZ.get(0).get("seat_number"), ersZ.get(0).get("seat_number"));
            assertEquals(regZ.get(1).get("seat_number"), ersZ.get(1).get("seat_number"));
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)", sA.getId(), sZ.getId());
            examSessionRepository.deleteById(sA.getId());
            examSessionRepository.deleteById(sZ.getId());
            examScheduleRepository.deleteById(schedule.getId());
            roomRepository.deleteById(roomZ.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#2][ESS-65] Two instances sharing DB: recipient 2 claimed at 07:03 keeps 07:03 lease and is NOT reclaimed by node B")
    void twoInstanceReminderScan_WhenClockAdvancesMidScan_Recipient2UsesFreshClaimTimeAndSendsStrictlyOnce() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2028, 8, 20);
        LocalDateTime t0700 = LocalDateTime.of(2028, 8, 19, 7, 0);
        LocalDateTime t0703 = LocalDateTime.of(2028, 8, 19, 7, 3);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REM_2NODE_" + System.currentTimeMillis())
                .status("PUBLISHED").isLocked(true)
                .startDate(examDate.minusDays(1)).endDate(examDate.plusDays(2)).build());
        ExamSession session = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv("REM2N_01").fullName("Nguyễn Một").classGroup("CNTT46A").sbd("R2N_001").seatNumber(1).build());
        session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv("REM2N_02").fullName("Trần Hai").classGroup("CNTT46A").sbd("R2N_002").seatNumber(2).build());
        ExamSession savedSession = examSessionRepository.save(session);

        MutableClock sharedClock = new MutableClock(t0700, EmailNotificationService.DEFAULT_BUSINESS_ZONE);
        EmailNotificationService nodeA = new EmailNotificationService();
        EmailNotificationService nodeB = new EmailNotificationService();
        try {
            AtomicInteger totalSmtpCalls = new AtomicInteger();
            CountDownLatch recipient2EnteredSmtp = new CountDownLatch(1);
            CountDownLatch releaseRecipient2Smtp = new CountDownLatch(1);

            nodeA.setExamSessionRepository(examSessionRepository);
            nodeA.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeA.setTransactionManager(transactionManager);
            nodeA.setClock(sharedClock);
            nodeA.setPendingLeaseTimeout(Duration.ofMinutes(2));
            nodeA.setRetryBackoffMs(0L);
            nodeA.setMailDeliveryClient((to, subj, body) -> {
                totalSmtpCalls.incrementAndGet();
                if ("rem2n_01@student.qnu.edu.vn".equalsIgnoreCase(to)) {
                    // After sending recipient 1, advance clock to 07:03 BEFORE A claims recipient 2
                    sharedClock.set(t0703);
                } else if ("rem2n_02@student.qnu.edu.vn".equalsIgnoreCase(to)) {
                    recipient2EnteredSmtp.countDown();
                    try {
                        releaseRecipient2Smtp.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });

            nodeB.setExamSessionRepository(examSessionRepository);
            nodeB.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeB.setTransactionManager(transactionManager);
            nodeB.setClock(sharedClock);
            nodeB.setPendingLeaseTimeout(Duration.ofMinutes(2));
            nodeB.setRetryBackoffMs(0L);
            nodeB.setMailDeliveryClient((to, subj, body) -> totalSmtpCalls.incrementAndGet());

            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<Integer> nodeAFuture = pool.submit(() -> nodeA.scanAndSend24hReminders(t0700, schedule.getId()));
                assertTrue(recipient2EnteredSmtp.await(5, TimeUnit.SECONDS),
                        "Node A must claim recipient 2 at 07:03 and enter SMTP");

                // Verify DB PENDING timestamp for recipient 2 is 07:03 (not stale 07:00)
                java.sql.Timestamp r2Updated = jdbcTemplate.queryForObject(
                        "SELECT updated_at FROM notification_dispatch_logs WHERE schedule_id = ? AND recipient = 'rem2n_02@student.qnu.edu.vn'",
                        java.sql.Timestamp.class, schedule.getId());
                assertEquals(t0703, r2Updated.toLocalDateTime(),
                        "Recipient 2 PENDING lease must start at 07:03 when claimed, not scan start 07:00");

                // Node B scans at 07:03 while A is actively sending recipient 2 -> must send 0
                int nodeBSent = nodeB.scanAndSend24hReminders(t0703, schedule.getId());
                assertEquals(0, nodeBSent, "Node B must NOT reclaim recipient 2 freshly claimed at 07:03");

                releaseRecipient2Smtp.countDown();
                assertEquals(2, nodeAFuture.get(10, TimeUnit.SECONDS));
                assertEquals(2, totalSmtpCalls.get(), "Strictly 2 SMTP calls for 2 recipients across both nodes");
            } finally {
                releaseRecipient2Smtp.countDown();
                pool.shutdownNow();
            }
        } finally {
            nodeA.shutdownLeaseHeartbeat();
            nodeB.shutdownLeaseHeartbeat();
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#3][ESS-55] Two instances sharing DB: lease heartbeat blocks node B duplicate during 3m SMTP, while crashed node orphan is recovered")
    void twoInstancePublishDelivery_HeartbeatPreventsDuplicateDuringSlowSmtp_AndRecoversCrashedOrphan() throws Exception {
        Room room = roomRepository.findAll().get(0);
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2028, 9, 10);
        LocalDateTime t0 = LocalDateTime.of(2028, 9, 5, 10, 0);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("PUB_2NODE_" + System.currentTimeMillis())
                .status("PUBLISHED").isLocked(true)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());
        ExamSession session = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder().examSession(session)
                .mssv("PUB2N_01").fullName("Nguyễn Slow").classGroup("CNTT46A").sbd("P2N_001").seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);

        MutableClock sharedClock = new MutableClock(t0, EmailNotificationService.DEFAULT_BUSINESS_ZONE);
        EmailNotificationService nodeA = new EmailNotificationService();
        EmailNotificationService nodeB = new EmailNotificationService();
        try {
            AtomicInteger totalSmtpCalls = new AtomicInteger();
            CountDownLatch smtpEntered = new CountDownLatch(1);
            CountDownLatch allowSmtpFinish = new CountDownLatch(1);

            nodeA.setExamSessionRepository(examSessionRepository);
            nodeA.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeA.setTransactionManager(transactionManager);
            nodeA.setClock(sharedClock);
            nodeA.setPendingLeaseTimeout(Duration.ofMinutes(2));
            nodeA.setLeaseHeartbeatInterval(Duration.ofMillis(40));
            nodeA.setRetryBackoffMs(0L);
            nodeA.setMailDeliveryClient((to, subj, body) -> {
                totalSmtpCalls.incrementAndGet();
                smtpEntered.countDown();
                try {
                    allowSmtpFinish.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            nodeB.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            nodeB.setClock(sharedClock);
            nodeB.setPendingLeaseTimeout(Duration.ofMinutes(2));
            nodeB.setRetryBackoffMs(0L);
            nodeB.setMailDeliveryClient((to, subj, body) -> totalSmtpCalls.incrementAndGet());

            try {
                TransactionTemplate pubTx = new TransactionTemplate(transactionManager);
                pubTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                pubTx.executeWithoutResult(status -> nodeA.sendPublicationNotification(schedule.getId()));
                assertTrue(smtpEntered.await(5, TimeUnit.SECONDS), "Node A must enter SMTP");

                // Simulate 3 minutes passing while Node A is alive and renewing its DB lease via heartbeat
                for (int m = 1; m <= 3; m++) {
                    LocalDateTime target = t0.plusMinutes(m);
                    sharedClock.set(target);
                    long deadline = System.currentTimeMillis() + 3000;
                    while (System.currentTimeMillis() < deadline) {
                        java.sql.Timestamp updated = jdbcTemplate.queryForObject(
                                "SELECT updated_at FROM notification_dispatch_logs WHERE schedule_id = ? AND recipient = 'pub2n_01@student.qnu.edu.vn'",
                                java.sql.Timestamp.class, schedule.getId());
                        if (updated != null && !updated.toLocalDateTime().isBefore(target)) {
                            break;
                        }
                        Thread.sleep(25L);
                    }
                }

                // Node B sweeps at t0 + 3m -> must NOT reclaim live Node A's active email
                int reclaimedByB = nodeB.recoverStalePendingPublishEmails(t0.plusMinutes(3));
                assertEquals(0, reclaimedByB, "Node B must not reclaim email while Node A's DB lease heartbeat is active");

                allowSmtpFinish.countDown();
                nodeA.getLastAsyncDispatch().get(10, TimeUnit.SECONDS);
                assertEquals(1, totalSmtpCalls.get(), "Strictly 1 SMTP delivery across both instances for active slow send");

                // Crashed-node orphan (no active heartbeat) MUST still be recovered by Node B after 3 minutes
                NotificationDispatchLog crashedOrphan = notificationDispatchLogRepository.saveAndFlush(
                        NotificationDispatchLog.builder()
                                .scheduleId(schedule.getId())
                                .notificationType("PUBLISH")
                                .recipient("crashed_orphan@student.qnu.edu.vn")
                                .recipientRole("STUDENT")
                                .subject("[ESS] Thông báo lịch thi #" + schedule.getId())
                                .body("Orphan from crashed node")
                                .status("PENDING")
                                .retryCount(0)
                                .leaseVersion(0L)
                                .dispatchedAt(t0)
                                .updatedAt(t0)
                                .build());
                jdbcTemplate.update("UPDATE notification_dispatch_logs SET updated_at = ? WHERE id = ?",
                        java.sql.Timestamp.valueOf(t0), crashedOrphan.getId());

                int recoveredOrphans = nodeB.recoverStalePendingPublishEmails(t0.plusMinutes(3));
                assertEquals(1, recoveredOrphans, "Node B must recover orphaned PENDING row from crashed node");
                assertEquals(2, totalSmtpCalls.get());
                assertEquals("SENT", jdbcTemplate.queryForObject(
                        "SELECT status FROM notification_dispatch_logs WHERE id = ?", String.class, crashedOrphan.getId()));
            } finally {
                allowSmtpFinish.countDown();
            }
        } finally {
            nodeA.shutdownLeaseHeartbeat();
            nodeB.shutdownLeaseHeartbeat();
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review V24 Check] DRAFT schedule with temporary V24 _DUP_ placeholder is normalized to clean FR-12 SBD on ensureUniqueSbdsBeforeLock")
    void draftScheduleWithV24DupPlaceholder_IsReplacedByStandardizedSbdBeforePublish() {
        Room room = roomRepository.save(Room.builder()
                .roomCode("A1109").building("A").capacity(40).roomType("THEORY").isActive(true).build());
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2029, 2, 10);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2029").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());

        ExamSession s1 = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s1.getRegistrations().add(StudentRegistration.builder().examSession(s1)
                .mssv("DUP_FIX_01").fullName("Nguyễn Văn Một").classGroup("CNTT46A")
                .sbd("HK129_A1109_001").seatNumber(1).build());
        s1 = examSessionRepository.save(s1);

        ExamSession s2 = ExamSession.builder().examSchedule(schedule).room(room).subject(subject)
                .examDate(examDate).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        s2.getRegistrations().add(StudentRegistration.builder().examSession(s2)
                .mssv("DUP_FIX_02").fullName("Trần Thị Hai").classGroup("CNTT46A")
                .sbd("A1109-001_DUP_42").seatNumber(1).build());
        s2 = examSessionRepository.save(s2);

        examRoomStudentRepository.saveAndFlush(ExamRoomStudent.builder()
                .examSessionId(s2.getId()).examScheduleId(schedule.getId())
                .mssv("DUP_FIX_02").fullName("Trần Thị Hai").classGroup("CNTT46A")
                .seatNumber(1).sbdCode("A1109-001_DUP_42").build());

        try {
            seatingRollCallService.ensureUniqueSbdsBeforeLock(schedule.getId());

            String s2RegSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, s2.getId());
            String s2RoomSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, s2.getId());

            assertEquals("HK129_A1109_002", s2RegSbd, "Temporary _DUP_ placeholder must be replaced with FR-12 SBD");
            assertEquals("HK129_A1109_002", s2RoomSbd);
            assertFalse(s2RegSbd.contains("_DUP_"));
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)", s1.getId(), s2.getId());
            examSessionRepository.deleteById(s1.getId());
            examSessionRepository.deleteById(s2.getId());
            examScheduleRepository.deleteById(schedule.getId());
            roomRepository.deleteById(room.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-#1][ESS-66] Drag-and-drop moving session from A1.101 to A2.110 then approve/publish updates SBD to HK133_A2110_001 everywhere")
    void dragDropMoveSessionToNewRoom_ApproveAndPublish_UpdatesSbdAcrossBothTablesAndStudentPortal() {
        Room roomA1 = roomRepository.findByRoomCode("A1.101").orElseThrow();
        Room roomA2 = roomRepository.findByRoomCode("A2.110").orElseThrow();
        // The shared MATH101 seed has legacy THEORY format. Use an explicit synthetic MCQ
        // so this SBD lifecycle regression exercises a valid one-invigilator schedule.
        Subject subject = subjectRepository.saveAndFlush(Subject.builder()
                .subjectCode("QA-DND-MCQ-" + UUID.randomUUID().toString().substring(0, 8))
                .subjectName("Synthetic general MCQ").isGeneral(true).faculty("TOAN")
                .examFormat("MULTIPLE_CHOICE").defaultDuration(90).expectedStudents(1)
                .specialRoomRequirement("NONE").build());
        List<Invigilator> invs = invigilatorRepository.findAll();
        LocalDate examDate = LocalDate.of(2033, 1, 15);
        String mssv = "DND_SBD_" + (System.currentTimeMillis() % 100000);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2033").status("DRAFT").isLocked(false)
                .startDate(examDate).endDate(examDate.plusDays(2)).build());

        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(roomA1).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(invs.get(0))))
                .registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv(mssv).fullName("Nguyễn Văn Kéo Thả").classGroup("CNTT46A").build());
        session = examSessionRepository.save(session);

        try {
            // 1) Assign SBD in A1.101 -> HK133_A1101_001
            List<SeatingCandidateDTO> initial = seatingRollCallService.autoSortAndGenerateSbd(session.getId());
            assertEquals("HK133_A1101_001", initial.get(0).getSbd());

            // 2) Drag-and-drop whole session from A1.101 to A2.110
            DragDropResultDTO moved = examScheduleService.moveSession(DragDropDTO.builder()
                    .sessionId(session.getId())
                    .targetRoomId(roomA2.getId())
                    .targetDate(examDate)
                    .targetTimeSlot(1)
                    .build());
            assertTrue(moved.isMoved(), "Session must move cleanly to A2.110");

            // 3) Submit -> Approve -> Publish
            scheduleLifecycleService.submitForApproval(schedule.getId(), "exam_officer");
            scheduleLifecycleService.approveSchedule(schedule.getId(), "admin");
            scheduleLifecycleService.publishSchedule(schedule.getId(), "admin");

            String regSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, session.getId());
            String roomSbd = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, session.getId());
            assertEquals("HK133_A2110_001", regSbd, "student_registrations must reflect new room A2.110 in SBD");
            assertEquals("HK133_A2110_001", roomSbd, "exam_room_students must reflect new room A2.110 in SBD");

            List<StudentPersonalExamDTO> portal = studentPortalService.getMyExamSchedule(mssv);
            assertEquals(1, portal.size());
            assertEquals("A2.110", portal.get(0).getRoomCode());
            assertEquals("HK133_A2110_001", portal.get(0).getSbd(),
                    "Student portal must show matching HK133_A2110_001 for room A2.110");
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", session.getId());
            examSessionRepository.deleteById(session.getId());
            examScheduleRepository.deleteById(schedule.getId());
            subjectRepository.deleteById(subject.getId());
        }
    }

    @Test
    @DisplayName("[Review P2-#3][ESS-65] Retrying a FAILED reminder after room change updates examLabel, subject, and body in SENT history")
    void reminderRetryAfterRoomChange_PersistsUpdatedExamLabelSubjectAndBodyInHistory() {
        Room roomA1 = roomRepository.findByRoomCode("A1.101").orElseThrow();
        Room roomA2 = roomRepository.findByRoomCode("A2.110").orElseThrow();
        Subject subject = subjectRepository.findAll().get(0);
        LocalDate examDate = LocalDate.of(2028, 11, 20);
        LocalDateTime referenceNow = LocalDateTime.of(2028, 11, 19, 7, 0);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("REM_ROOM_CHG_" + System.currentTimeMillis())
                .status("PUBLISHED").isLocked(true)
                .startDate(examDate.minusDays(1)).endDate(examDate.plusDays(2)).build());
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(roomA1).subject(subject)
                .examDate(examDate).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv("REM_CHG_01").fullName("Lê Đổi Phòng")
                .classGroup("CNTT46A").sbd("RCHG_001").seatNumber(1).build());
        ExamSession savedSession = examSessionRepository.save(session);

        EmailNotificationService node = new EmailNotificationService();
        try {
            node.setExamSessionRepository(examSessionRepository);
            node.setNotificationDispatchLogRepository(notificationDispatchLogRepository);
            node.setTransactionManager(transactionManager);
            node.setRetryBackoffMs(0L);

            // 1) First scan fails while session is at A1.101 -> DB stores FAILED with A1.101
            node.setMailDeliveryClient((to, subj, body) -> {
                throw new RuntimeException("Temporary SMTP error at A1.101");
            });
            assertEquals(0, node.scanAndSend24hReminders(referenceNow, schedule.getId()));
            Map<String, Object> failedRow = jdbcTemplate.queryForMap(
                    "SELECT status, exam_label, body FROM notification_dispatch_logs WHERE schedule_id = ?",
                    schedule.getId());
            assertEquals("FAILED", failedRow.get("status"));
            assertTrue(failedRow.get("exam_label").toString().contains("A1.101"));

            // 2) Move session room to A2.110 and retry reminder -> succeeds with A2.110
            jdbcTemplate.update("UPDATE exam_sessions SET room_id = ? WHERE id = ?", roomA2.getId(), savedSession.getId());
            List<String> sentBodies = new ArrayList<>();
            node.setMailDeliveryClient((to, subj, body) -> sentBodies.add(body));
            assertEquals(1, node.scanAndSend24hReminders(referenceNow.plusMinutes(5), schedule.getId()));
            assertEquals(1, sentBodies.size());
            assertTrue(sentBodies.get(0).contains("A2.110"));

            // 3) SENT history in DB and getReminder24hSummary must reflect A2.110, NOT stale A1.101
            Map<String, Object> sentRow = jdbcTemplate.queryForMap(
                    "SELECT status, exam_label, body FROM notification_dispatch_logs WHERE schedule_id = ?",
                    schedule.getId());
            assertEquals("SENT", sentRow.get("status"));
            assertTrue(sentRow.get("exam_label").toString().contains("A2.110"),
                    "SENT history exam_label must be updated to A2.110, got: " + sentRow.get("exam_label"));
            assertFalse(sentRow.get("exam_label").toString().contains("A1.101"),
                    "SENT history exam_label must not keep stale room A1.101");
            assertTrue(sentRow.get("body").toString().contains("A2.110"),
                    "SENT history body must record the actual body sent for A2.110");

            Reminder24hSummaryDTO summary = node.getReminder24hSummary();
            assertTrue(summary.getHistory().stream()
                    .anyMatch(h -> "rem_chg_01@student.qnu.edu.vn".equals(h.getRecipientEmail())
                            && "SENT".equals(h.getStatus())
                            && h.getExamLabel().contains("A2.110")));
        } finally {
            node.shutdownLeaseHeartbeat();
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }

    @Test
    @DisplayName("[Review P1-Swap] publishSchedule succeeds when two rooms hold each other's old SBDs under uk_student_reg_schedule_sbd")
    void publishSchedule_WhenTwoRoomsHoldSwappedOldSbds_SucceedsWithoutUniqueKeyCollision() {
        Room roomA1 = roomRepository.findByRoomCode("A1.101").orElseThrow();
        Room roomA2 = roomRepository.findByRoomCode("A2.110").orElseThrow();
        // The shared MATH101 seed has legacy THEORY format. Use an explicit synthetic MCQ
        // so this SBD lifecycle regression exercises a valid one-invigilator schedule.
        Subject subject = subjectRepository.saveAndFlush(Subject.builder()
                .subjectCode("QA-SWP-MCQ-" + UUID.randomUUID().toString().substring(0, 8))
                .subjectName("Synthetic general MCQ").isGeneral(true).faculty("TOAN")
                .examFormat("MULTIPLE_CHOICE").defaultDuration(90).expectedStudents(2)
                .specialRoomRequirement("NONE").build());
        List<Invigilator> invigilators = invigilatorRepository.findAll();
        assertTrue(invigilators.size() >= 4, "Seed must provide at least 4 invigilators");

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK2 2034")
                .status("APPROVED")
                .isLocked(false)
                .startDate(LocalDate.of(2034, 6, 10))
                .endDate(LocalDate.of(2034, 6, 20))
                .build());
        String mssv1 = "SWP_A1_" + (System.currentTimeMillis() % 100000);
        String mssv2 = "SWP_A2_" + (System.currentTimeMillis() % 100000);
        ExamSession s1 = ExamSession.builder()
                .examSchedule(schedule).room(roomA1).subject(subject)
                .examDate(LocalDate.of(2034, 6, 12)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(invigilators.get(0))))
                .registrations(new ArrayList<>()).build();
        s1.getRegistrations().add(StudentRegistration.builder()
                .examSession(s1).mssv(mssv1).fullName("Nguyễn Văn An").classGroup("CNTT46A")
                .sbd("HK234_A2110_001").seatNumber(1).build());

        ExamSession s2 = ExamSession.builder()
                .examSchedule(schedule).room(roomA2).subject(subject)
                .examDate(LocalDate.of(2034, 6, 12)).timeSlot(2).durationMinutes(90).status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(invigilators.get(2))))
                .registrations(new ArrayList<>()).build();
        s2.getRegistrations().add(StudentRegistration.builder()
                .examSession(s2).mssv(mssv2).fullName("Trần Thị Bình").classGroup("CNTT46A")
                .sbd("HK234_A1101_001").seatNumber(1).build());

        ExamSession savedS1 = examSessionRepository.save(s1);
        ExamSession savedS2 = examSessionRepository.save(s2);
        try {
            scheduleLifecycleService.publishSchedule(schedule.getId(), "admin");
            CompletableFuture<Void> dispatch = emailNotificationService.getLastAsyncDispatch();
            if (dispatch != null) {
                dispatch.join();
            }

            String regSbd1 = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, savedS1.getId());
            String regSbd2 = jdbcTemplate.queryForObject(
                    "SELECT sbd FROM student_registrations WHERE exam_session_id = ?", String.class, savedS2.getId());
            String ersSbd1 = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, savedS1.getId());
            String ersSbd2 = jdbcTemplate.queryForObject(
                    "SELECT sbd_code FROM exam_room_students WHERE exam_session_id = ?", String.class, savedS2.getId());

            assertEquals("HK234_A1101_001", regSbd1);
            assertEquals("HK234_A1101_001", ersSbd1);
            assertEquals("HK234_A2110_001", regSbd2);
            assertEquals("HK234_A2110_001", ersSbd2);
        } finally {
            jdbcTemplate.update("DELETE FROM notification_dispatch_logs WHERE schedule_id = ?", schedule.getId());
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id IN (?, ?)", savedS1.getId(), savedS2.getId());
            examSessionRepository.deleteById(savedS1.getId());
            examSessionRepository.deleteById(savedS2.getId());
            examScheduleRepository.deleteById(schedule.getId());
            subjectRepository.deleteById(subject.getId());
        }
    }

    @Test
    @DisplayName("[Review P2-Seat] preview and ensureUniqueSbdsBeforeLock both assign seat 1 when seat 2 is occupied")
    void previewAndLockSchedule_WhenSeat2OccupiedAndOtherUnseated_BothAssignSeat1Consistently() {
        Room roomA1 = roomRepository.findByRoomCode("A1.101").orElseThrow();
        Subject subject = subjectRepository.findAll().get(0);
        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("HK1 2035")
                .status("DRAFT")
                .isLocked(false)
                .startDate(LocalDate.of(2035, 1, 10))
                .endDate(LocalDate.of(2035, 1, 20))
                .build());
        String mssvAn = "SEAT_A_" + (System.currentTimeMillis() % 100000);
        String mssvBinh = "SEAT_B_" + (System.currentTimeMillis() % 100000);
        ExamSession session = ExamSession.builder()
                .examSchedule(schedule).room(roomA1).subject(subject)
                .examDate(LocalDate.of(2035, 1, 12)).timeSlot(1).durationMinutes(90).status("SCHEDULED")
                .registrations(new ArrayList<>()).build();
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv(mssvAn).fullName("Nguyễn Văn An").classGroup("CNTT46A")
                .sbd(null).seatNumber(null).build());
        session.getRegistrations().add(StudentRegistration.builder()
                .examSession(session).mssv(mssvBinh).fullName("Trần Thị Bình").classGroup("CNTT46A")
                .sbd("HK135_A1101_002").seatNumber(2).build());
        ExamSession savedSession = examSessionRepository.save(session);

        try {
            List<SeatingCandidateDTO> sessionPreview = seatingRollCallService.previewSessionStudents(savedSession.getId());
            List<SeatingCandidateDTO> roomPreview = seatingRollCallService.previewSeatingForScheduleRoom(
                    schedule.getId(), roomA1.getId(), savedSession.getId());

            int previewSeatAn = sessionPreview.stream().filter(c -> mssvAn.equals(c.getMssv())).findFirst().orElseThrow().getSeatNumber();
            int roomPreviewSeatAn = roomPreview.stream().filter(c -> mssvAn.equals(c.getMssv())).findFirst().orElseThrow().getSeatNumber();
            assertEquals(1, previewSeatAn);
            assertEquals(1, roomPreviewSeatAn);

            seatingRollCallService.ensureUniqueSbdsBeforeLock(schedule.getId());

            Integer lockedRegSeatAn = jdbcTemplate.queryForObject(
                    "SELECT seat_number FROM student_registrations WHERE exam_session_id = ? AND mssv = ?",
                    Integer.class, savedSession.getId(), mssvAn);
            Integer lockedErsSeatAn = jdbcTemplate.queryForObject(
                    "SELECT seat_number FROM exam_room_students WHERE exam_session_id = ? AND mssv = ?",
                    Integer.class, savedSession.getId(), mssvAn);
            Integer lockedRegSeatBinh = jdbcTemplate.queryForObject(
                    "SELECT seat_number FROM student_registrations WHERE exam_session_id = ? AND mssv = ?",
                    Integer.class, savedSession.getId(), mssvBinh);

            assertEquals(1, lockedRegSeatAn, "Locked seat in student_registrations must match preview seat 1 (not 3)");
            assertEquals(1, lockedErsSeatAn, "Locked seat in exam_room_students must match preview seat 1 (not 3)");
            assertEquals(2, lockedRegSeatBinh);
        } finally {
            jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id = ?", savedSession.getId());
            examSessionRepository.deleteById(savedSession.getId());
            examScheduleRepository.deleteById(schedule.getId());
        }
    }
}
