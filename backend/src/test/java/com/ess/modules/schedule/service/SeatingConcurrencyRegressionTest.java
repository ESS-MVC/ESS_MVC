package com.ess.modules.schedule.service;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression test riêng cho BUG-BE-05:
 * 5 luồng song song gọi generateSeatingForScheduleRoom(1L, 1L) không được ném
 * ObjectOptimisticLockingFailureException (HTTP 500) và không tạo bản ghi trùng trong exam_room_students.
 */
@SpringBootTest
class SeatingConcurrencyRegressionTest {

    @Autowired
    private SeatingRollCallService seatingRollCallService;

    @Autowired
    private ExamRoomStudentRepository examRoomStudentRepository;

    @Autowired
    private ExamScheduleRepository examScheduleRepository;

    @Test
    @DisplayName("BUG-BE-05 Regression: 5 luồng song song POST /seating không được ném 500/OptimisticLock và không trùng DB")
    void fiveConcurrentSeatingCallsShouldNotThrow500OrCreateDuplicates() throws Exception {
        ExamSchedule schedule1 = examScheduleRepository.findById(1L).orElseThrow();
        String originalStatus = schedule1.getStatus();
        boolean originalLocked = schedule1.isLocked();
        try {
            if (!"DRAFT".equalsIgnoreCase(originalStatus) || originalLocked) {
                schedule1.setStatus("DRAFT");
                schedule1.setLocked(false);
                examScheduleRepository.saveAndFlush(schedule1);
            }

            // Warm-up tạo sẵn dữ liệu exam_room_students trước khi 5 luồng đồng thời xóa/ghi lại
            seatingRollCallService.generateSeatingForScheduleRoom(1L, 1L);

            int threads = 5;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Throwable>> futures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        seatingRollCallService.generateSeatingForScheduleRoom(1L, 1L);
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> f : futures) {
                Throwable t = f.get(15, TimeUnit.SECONDS);
                if (t != null) {
                    errors.add(t);
                }
            }
            pool.shutdownNow();

            assertTrue(errors.isEmpty(),
                    "Không được phát sinh exception (HTTP 500) khi 5 luồng song song gọi seating, nhưng gặp "
                            + errors.size() + " lỗi: " + (errors.isEmpty() ? "" : errors.get(0).toString()));
            assertTrue(examRoomStudentRepository.count() > 0, "Bảng exam_room_students phải có dữ liệu sau khi xếp chỗ");
        } finally {
            ExamSchedule restore = examScheduleRepository.findById(1L).orElse(null);
            if (restore != null) {
                restore.setStatus(originalStatus);
                restore.setLocked(originalLocked);
                examScheduleRepository.saveAndFlush(restore);
            }
        }
    }
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("SBD current reads protect late committed peer claims and NULL/mismatched legacy schedule references")
    void allocatorWithEarlierSnapshotReservesLatePeerAndLegacyClaimsWithoutDuplicateSbd() throws Exception {
        String term = "SBDQA" + UUID.randomUUID().toString().replace("-", "").substring(0, 9);
        String otherTerm = term + "-OTHER";
        jdbc.update("INSERT INTO exam_schedules(academic_term,status,is_locked) VALUES (?,'DRAFT',0),(?,'DRAFT',0)", term, otherTerm);
        Long schedule = jdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term=?", Long.class, term);
        Long other = jdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term=?", Long.class, otherTerm);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch writerCommitted = new CountDownLatch(1);
        try {
            jdbc.update("INSERT INTO exam_sessions(exam_schedule_id,room_id,subject_id,exam_date,time_slot) VALUES " +
                    "(?,1,1,'2035-01-01',1),(?,1,1,'2035-01-02',1),(?,1,1,'2035-01-03',1)", schedule,schedule,other);
            Long moving = jdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id=? AND exam_date='2035-01-01'",Long.class,schedule);
            Long peer = jdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id=? AND exam_date='2035-01-02'",Long.class,schedule);
            Long foreignPeer = jdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id=? AND exam_date='2035-01-03'",Long.class,other);
            String room = jdbc.queryForObject("SELECT room_code FROM rooms WHERE id=1",String.class);
            String one = StandardCandidateNumbers.format(term,room,1);
            String two = StandardCandidateNumbers.format(term,room,2);
            String three = StandardCandidateNumbers.format(term,room,3);
            String four = StandardCandidateNumbers.format(term,room,4);
            String five = StandardCandidateNumbers.format(term,room,5);
            jdbc.update("INSERT INTO student_registrations(exam_session_id,mssv,full_name) VALUES (?, 'SBD-QA-MOVING','Synthetic moving student')", moving);
            // One peer has a legacy wrong schedule_id, another has the right stored schedule but a different owning session.
            jdbc.update("INSERT INTO exam_room_students(exam_session_id,exam_schedule_id,mssv,full_name,seat_number,sbd_code) VALUES (?,?, 'SBD-QA-MISMATCH','Legacy mismatch',1,?)",peer,other,three);
            jdbc.update("INSERT INTO exam_room_students(exam_session_id,exam_schedule_id,mssv,full_name,seat_number,sbd_code) VALUES (?,?, 'SBD-QA-STORED','Legacy stored scope',1,?)",foreignPeer,schedule,four);
            Future<?> writer = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT id FROM exam_schedules WHERE id=? FOR UPDATE",Long.class,schedule);
                jdbc.update("INSERT INTO student_registrations(exam_session_id,mssv,full_name,sbd) VALUES (?, 'SBD-QA-CLAIM','Late committed claim',?)",peer,one);
                jdbc.update("INSERT INTO exam_room_students(exam_session_id,exam_schedule_id,mssv,full_name,seat_number,sbd_code) VALUES (?,NULL,'SBD-QA-NULL','Late legacy null',2,?)",peer,two);
                ready.countDown();
                try {
                    if (!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Lock release timeout");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }));
            assertTrue(ready.await(5,TimeUnit.SECONDS), "Writer holds the parent lock and new claims are uncommitted");
            CountDownLatch snapshotEstablished = new CountDownLatch(1);
            String lateClaimCount = "SELECT COUNT(*) FROM student_registrations WHERE exam_session_id=? AND sbd=?";
            TransactionTemplate snapshotTx = new TransactionTemplate(transactionManager);
            snapshotTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            Future<?> allocator = pool.submit(() -> snapshotTx.executeWithoutResult(tx -> {
                // This real nonlocking read establishes an InnoDB consistent snapshot
                // while the writer's late claims are still uncommitted.
                assertEquals(0,jdbc.queryForObject(lateClaimCount,Integer.class,peer,one).intValue());
                snapshotEstablished.countDown();
                try {
                    if (!writerCommitted.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("Writer commit timeout");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                // The same transaction must still observe the old snapshot. The allocator's
                // locking current reads then have to include claims absent from that snapshot.
                assertEquals(0,jdbc.queryForObject(lateClaimCount,Integer.class,peer,one).intValue());
                seatingRollCallService.autoSortAndGenerateSbd(moving);
            }));
            assertTrue(snapshotEstablished.await(5,TimeUnit.SECONDS), "Allocator has established the old consistent snapshot");
            release.countDown();
            writer.get(10,TimeUnit.SECONDS);
            assertEquals(1,jdbc.queryForObject(lateClaimCount,Integer.class,peer,one).intValue(),
                    "Writer's claim is committed outside the allocator's snapshot");
            writerCommitted.countDown();
            allocator.get(15,TimeUnit.SECONDS);
            assertEquals(five,jdbc.queryForObject("SELECT sbd FROM student_registrations WHERE exam_session_id=?",String.class,moving));
            assertEquals(five,jdbc.queryForObject("SELECT sbd_code FROM exam_room_students WHERE exam_session_id=?",String.class,moving));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM student_registrations sr JOIN exam_room_students ers ON sr.exam_session_id=ers.exam_session_id AND sr.mssv=ers.mssv AND sr.sbd=ers.sbd_code AND sr.seat_number=ers.seat_number WHERE sr.exam_session_id=?",Integer.class,moving));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM exam_room_students WHERE exam_session_id=? AND exam_schedule_id IS NULL AND sbd_code=?",Integer.class,peer,two));
        } finally {
            release.countDown();
            writerCommitted.countDown();
            pool.shutdownNow();
            pool.awaitTermination(20,TimeUnit.SECONDS);
            jdbc.update("DELETE FROM exam_schedules WHERE id IN (?,?)",schedule,other);
        }
    }

    @Test
    @DisplayName("Bulk seating mirror and managed registration batches rollback with the caller")
    void reseatingRollsBackBothTablesAndOriginalIdentityRows() {
        String term = "SBDBATCH" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        jdbc.update("INSERT INTO exam_schedules(academic_term,status,is_locked) VALUES (?,'DRAFT',0)",term);
        Long schedule = jdbc.queryForObject("SELECT id FROM exam_schedules WHERE academic_term=?",Long.class,term);
        try {
            jdbc.update("INSERT INTO exam_sessions(exam_schedule_id,room_id,subject_id,exam_date,time_slot) VALUES (?,1,1,'2035-01-01',1)",schedule);
            Long session = jdbc.queryForObject("SELECT id FROM exam_sessions WHERE exam_schedule_id=?",Long.class,schedule);
            jdbc.update("INSERT INTO student_registrations(exam_session_id,mssv,full_name) VALUES (?,'BATCH-QA-A','An'),(?,'BATCH-QA-B','Binh')",session,session);
            var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
            boolean priorStatistics = statistics.isStatisticsEnabled();
            try {
                statistics.setStatisticsEnabled(true);
                long entityInserts = statistics.getEntityStatistics("com.ess.modules.schedule.entity.ExamRoomStudent").getInsertCount();
                seatingRollCallService.autoSortAndGenerateSbd(session);
                assertEquals(entityInserts, statistics.getEntityStatistics("com.ess.modules.schedule.entity.ExamRoomStudent").getInsertCount(),
                        "Managed seating must use the native mirror insert rather than IDENTITY entity inserts");
            } finally {
                statistics.setStatisticsEnabled(priorStatistics);
            }
            String regQuery = "SELECT id,mssv,sbd,seat_number FROM student_registrations WHERE exam_session_id=? ORDER BY id";
            String mirrorQuery = "SELECT id,exam_schedule_id,mssv,sbd_code,seat_number,created_at FROM exam_room_students WHERE exam_session_id=? ORDER BY id";
            var regs = jdbc.queryForList(regQuery,session);
            var mirror = jdbc.queryForList(mirrorQuery,session);
            assertEquals(2,regs.size());
            assertEquals(2,mirror.size());
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            var rollback = assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(tx -> {
                seatingRollCallService.generateSBD(session,"QA-NEW-PREFIX");
                assertNotEquals(regs,jdbc.queryForList(regQuery,session));
                assertNotEquals(mirror,jdbc.queryForList(mirrorQuery,session));
                assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM student_registrations sr JOIN exam_room_students ers ON sr.exam_session_id=ers.exam_session_id AND sr.mssv=ers.mssv AND sr.sbd=ers.sbd_code AND sr.seat_number=ers.seat_number WHERE sr.exam_session_id=?",Integer.class,session));
                throw new IllegalStateException("Rollback test");
            }));
            assertEquals("Rollback test", rollback.getMessage());
            assertEquals(regs,jdbc.queryForList(regQuery,session));
            assertEquals(mirror,jdbc.queryForList(mirrorQuery,session));
        } finally {
            jdbc.update("DELETE FROM exam_schedules WHERE id=?",schedule);
        }
    }

}

