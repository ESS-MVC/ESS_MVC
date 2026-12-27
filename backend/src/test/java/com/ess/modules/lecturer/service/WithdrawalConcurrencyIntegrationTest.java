package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.dto.WithdrawDTO;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DEFECT-03 TDD Integration Test: 10 parallel rounds of approve vs reject on the exact same WithdrawRequest.
 * Exactly 1 thread MUST succeed and 1 thread MUST fail in every single round (10/10).
 */
@SpringBootTest
class WithdrawalConcurrencyIntegrationTest {

    @Autowired private InvigilatorDutyService invigilatorDutyService;
    @Autowired private WithdrawalRequestService withdrawalRequestService;
    @Autowired private WithdrawalSubmissionService withdrawalSubmissionService;
    @Autowired private WithdrawRequestRepository withdrawRequestRepository;
    @Autowired private ExamScheduleRepository examScheduleRepository;
    @Autowired private ExamSessionRepository examSessionRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private SubjectRepository subjectRepository;
    @Autowired private InvigilatorRepository invigilatorRepository;
    @Autowired private PlatformTransactionManager withdrawalQaTransactions;
    @Autowired private JdbcTemplate withdrawalQaSql;

    @Test
    @DisplayName("DEFECT-03: 10/10 vòng chạy song song approve vs reject chỉ cho phép đúng 1 request thành công")
    void tenRoundsConcurrentApproveVsRejectAllowsExactlyOneSuccess() throws Exception {
        List<Room> rooms = roomRepository.findAll();
        List<Invigilator> invs = invigilatorRepository.findAll().stream()
                .filter(Invigilator::isActive)
                .toList();
        assertTrue(rooms.size() >= 1 && invs.size() >= 3);

        Subject generalSubj = subjectRepository.save(Subject.builder()
                .subjectCode("SYN-WD-" + Long.toUnsignedString(System.nanoTime())).subjectName("Synthetic concurrent MCQ")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").build());
        Room room = rooms.get(0);
        Invigilator orig = invs.get(0);
        Invigilator rep = invs.get(2);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA_CONC_WD_" + System.currentTimeMillis())
                .status("DRAFT")
                .isLocked(false)
                .build());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 1; round <= 10; round++) {
                final int currentRound = round;
                ExamSession session = examSessionRepository.save(ExamSession.builder()
                        .examSchedule(schedule)
                        .subject(generalSubj)
                        .room(room)
                        .examDate(LocalDate.of(2028, 1, 1).plusDays(round))
                        .timeSlot(1)
                        .durationMinutes(90)
                        .status("SCHEDULED")
                        .invigilators(new ArrayList<>(List.of(orig)))
                        .build());

                WithdrawRequest req = withdrawRequestRepository.save(WithdrawRequest.builder()
                        .teacherId(orig.getId())
                        .sessionId(session.getId())
                        .reason("Concurrency Round " + round)
                        .status("PENDING")
                        .build());

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch start = new CountDownLatch(1);
                AtomicInteger successes = new AtomicInteger(0);
                AtomicInteger failures = new AtomicInteger(0);

                Future<?> f1 = pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        invigilatorDutyService.approveWithdrawRequest(req.getId(), rep.getId(), "khaothi");
                        successes.incrementAndGet();
                    } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                        failures.incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                Future<?> f2 = pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        invigilatorDutyService.rejectWithdrawRequest(req.getId(), "Concurrent Reject " + currentRound, "khaothi");
                        successes.incrementAndGet();
                    } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                        failures.incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });

                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                f1.get(15, TimeUnit.SECONDS);
                f2.get(15, TimeUnit.SECONDS);

                assertEquals(1, successes.get(), "Round " + round + ": Phải có ĐÚNG 1 luồng thành công (không được 2!)");
                assertEquals(1, failures.get(), "Round " + round + ": Phải có ĐÚNG 1 luồng bị từ chối!");

                WithdrawRequest finalReq = withdrawRequestRepository.findById(req.getId()).orElseThrow();
                assertTrue("APPROVED".equals(finalReq.getStatus()) || "REJECTED".equals(finalReq.getStatus()));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("ESS-58: Upload minh chứng song song với xác nhận của GV thay thế không xoá peerConfirmedAt")
    void uploadWhilePeerConfirmDoesNotClearPeerConfirmation() throws Exception {
        List<Room> rooms = roomRepository.findAll();
        List<Invigilator> invs = invigilatorRepository.findAll().stream()
                .filter(Invigilator::isActive)
                .toList();
        assertTrue(rooms.size() >= 1 && invs.size() >= 3);

        Subject generalSubj = subjectRepository.save(Subject.builder()
                .subjectCode("SYN-WD-" + Long.toUnsignedString(System.nanoTime())).subjectName("Synthetic concurrent MCQ")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").build());
        Room room = rooms.get(0);
        Invigilator orig = invs.get(0);
        Invigilator substitute = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("QA_SUB_" + System.currentTimeMillis())
                .fullName("GV Thay")
                .email("qa.sub." + System.currentTimeMillis() + "@qnu.edu.vn")
                .facultyId(1L)
                .departmentId(10L)
                .maxDutySlots(8)
                .isActive(true)
                .build());

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA_UPLOAD_CONFIRM_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .startDate(LocalDate.of(2028, 1, 1))
                .endDate(LocalDate.of(2028, 1, 31))
                .isLocked(false)
                .build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(schedule)
                .subject(generalSubj)
                .room(room)
                .examDate(LocalDate.of(2028, 2, 1))
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(orig)))
                .build());
        WithdrawRequest req = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(orig.getId())
                .sessionId(session.getId())
                .proposedSubstituteId(substitute.getId())
                .reason("Upload while confirm")
                .status("PENDING_PEER")
                .build());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger successes = new AtomicInteger();
            AtomicInteger failures = new AtomicInteger();
            AtomicReference<Throwable> uploadError = new AtomicReference<>();
            AtomicReference<Throwable> confirmError = new AtomicReference<>();

            Future<?> upload = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    invigilatorDutyService.uploadWithdrawAttachment(
                            req.getId(), "minh_chung.pdf",
                            "%PDF-1.4\n%Valid PDF Content".getBytes(),
                            orig.getTeacherCode(), false);
                    successes.incrementAndGet();
                } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                    failures.incrementAndGet();
                    uploadError.set(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            Future<?> confirm = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    withdrawalRequestService.confirmPeerSwap(substitute.getTeacherCode(), req.getId());
                    successes.incrementAndGet();
                } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                    failures.incrementAndGet();
                    confirmError.set(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            upload.get(15, TimeUnit.SECONDS);
            confirm.get(15, TimeUnit.SECONDS);

            assertEquals(2, successes.get(), "Cả upload và xác nhận phải thành công. uploadError="
                            + uploadError.get() + ", confirmError=" + confirmError.get());
            assertEquals(0, failures.get());

            WithdrawRequest finalReq = withdrawRequestRepository.findById(req.getId()).orElseThrow();
            assertEquals("PENDING", finalReq.getStatus());
            assertNotNull(finalReq.getPeerConfirmedAt());
        } finally {
            pool.shutdownNow();
            invigilatorRepository.deleteById(substitute.getId());
        }
    }
    @Test
    @DisplayName("ESS-58: JSON resubmit song song upload không được thay PENDING bằng DRAFT mất tệp")
    void submitLegacyAndUploadDoNotReplacePendingWithDraft() throws Exception {
        List<Room> rooms = roomRepository.findAll();
        List<Invigilator> invs = invigilatorRepository.findAll().stream()
                .filter(Invigilator::isActive).toList();
        assertTrue(rooms.size() >= 1 && invs.size() >= 2);

        Subject generalSubj = subjectRepository.save(Subject.builder()
                .subjectCode("SYN-WD-" + Long.toUnsignedString(System.nanoTime())).subjectName("Synthetic concurrent MCQ")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").build());
        Room room = rooms.get(0);
        Invigilator orig = invs.get(0);

        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA_SUBMIT_UPLOAD_" + System.currentTimeMillis())
                .status("PUBLISHED")
                .startDate(LocalDate.of(2028, 1, 1))
                .endDate(LocalDate.of(2028, 12, 31))
                .isLocked(false)
                .build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(schedule)
                .subject(generalSubj)
                .room(room)
                .examDate(LocalDate.of(2028, 3, 1))
                .timeSlot(1)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(orig)))
                .build());
        WithdrawRequest draft = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(orig.getId())
                .sessionId(session.getId())
                .reason("Draft before resubmit")
                .status("DRAFT")
                .attachmentPath("withdrawals/old.pdf")
                .attachmentName("old.pdf")
                .build());

        WithdrawDTO resubmit = new WithdrawDTO();
        resubmit.setTeacherId(orig.getId());
        resubmit.setSessionId(session.getId());
        resubmit.setReason("Resubmit with upload");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger submitSuccess = new AtomicInteger();
            AtomicInteger submitFailures = new AtomicInteger();
            AtomicInteger uploadSuccess = new AtomicInteger();
            AtomicInteger uploadFailures = new AtomicInteger();
            AtomicReference<Throwable> uploadError = new AtomicReference<>();

            Future<?> submit = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    withdrawalSubmissionService.submitLegacy(resubmit);
                    submitSuccess.incrementAndGet();
                } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                    submitFailures.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            Future<?> upload = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    invigilatorDutyService.uploadWithdrawAttachment(
                            draft.getId(), "minh_chung.pdf",
                            "%PDF-1.4\n%Valid PDF Content".getBytes(),
                            orig.getTeacherCode(), false);
                    uploadSuccess.incrementAndGet();
                } catch (BusinessException | org.springframework.dao.DataAccessException e) {
                    uploadFailures.incrementAndGet();
                    uploadError.set(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            submit.get(15, TimeUnit.SECONDS);
            upload.get(15, TimeUnit.SECONDS);

            assertEquals(1, uploadSuccess.get(), "Upload phải thành công: " + uploadError.get());
            assertEquals(0, uploadFailures.get());
            WithdrawRequest finalReq = withdrawRequestRepository.findById(draft.getId()).orElseThrow();
            assertFalse("DRAFT".equals(finalReq.getStatus()),
                    "Không được để JSON resubmit đá về DRAFT: " + finalReq.getStatus());
            assertNotNull(finalReq.getAttachmentPath(), "Phải giữ tệp minh chứng sau khi upload");
            assertEquals("minh_chung.pdf", finalReq.getAttachmentName(),
                    "Upload phải thay liên kết tệp, không để tệp cũ/d mất");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("ESS-56 HC-05: countByInvigilatorId loại ca thuộc lịch ARCHIVED khỏi định mức")
    void countByInvigilatorIdExcludesArchivedSchedules() {
        Room room = roomRepository.findAll().stream().findFirst().orElseThrow();
        Subject subject = subjectRepository.findAll().stream().findFirst().orElseThrow();
        long suffix = System.currentTimeMillis();
        Invigilator invigilator = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("GVQA56" + suffix)
                .fullName("GV QA ESS-56")
                .email("qa56" + suffix + "@qnu.edu.vn")
                .maxDutySlots(8)
                .isActive(true)
                .build());

        ExamSchedule published = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA56_PUB_" + suffix).status("PUBLISHED").isLocked(false).build());
        ExamSchedule archived = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA56_ARCH_" + suffix).status("ARCHIVED").isLocked(false).build());

        examSessionRepository.save(ExamSession.builder()
                .examSchedule(published).subject(subject).room(room)
                .examDate(LocalDate.of(2028, 2, 1)).timeSlot(1).durationMinutes(90)
                .status("SCHEDULED").invigilators(new ArrayList<>(List.of(invigilator))).build());
        examSessionRepository.save(ExamSession.builder()
                .examSchedule(archived).subject(subject).room(room)
                .examDate(LocalDate.of(2028, 2, 2)).timeSlot(1).durationMinutes(90)
                .status("SCHEDULED").invigilators(new ArrayList<>(List.of(invigilator))).build());

        assertEquals(1, examSessionRepository.countByInvigilatorId(invigilator.getId()),
                "Định mức chỉ tính ca của lịch hiệu lực, không tính lịch ARCHIVED");
        assertEquals(1, examSessionRepository.countByExamScheduleIdAndInvigilatorId(published.getId(), invigilator.getId()));
        assertEquals(0, examSessionRepository.countByExamScheduleIdAndInvigilatorId(archived.getId(), invigilator.getId()));
    }


    @Test
    @DisplayName("#56: business rollback leaves no success audit; a later real approval writes once")
    void atomicApprovalAuditRollsBackWithDecisionAndLegacyAliasWritesOnce() {
        assertAtomicAuditDatabaseIsIsolated();

        String seed = "W56_" + Long.toUnsignedString(System.nanoTime());
        var room = roomRepository.save(Room.builder().roomCode(seed + "R").roomType("STANDARD")
                .capacity(25).isActive(true).build());
        Subject subject = subjectRepository.save(Subject.builder().subjectCode(seed + "S")
                .subjectName("Synthetic exam for atomic decision").isGeneral(false).examFormat("ESSAY").build());
        List<Invigilator> roster = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            roster.add(invigilatorRepository.save(Invigilator.builder().teacherCode(seed + "T" + i)
                    .fullName("Synthetic proctor " + i).facultyId(91L).departmentId(92L + i)
                    .maxDutySlots(8).isActive(true).build()));
        }
        Invigilator original = roster.get(0);
        Invigilator partner = roster.get(1);
        Invigilator replacement = roster.get(2);
        LocalDate day = LocalDate.now().plusDays(45);
        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("QA_W56_ATOMIC_" + System.nanoTime()).status("DRAFT").isLocked(false)
                .startDate(day.minusDays(1)).endDate(day.plusDays(1)).build());
        ExamSession session = examSessionRepository.save(ExamSession.builder().examSchedule(schedule)
                .subject(subject).room(room).examDate(day).timeSlot(1).durationMinutes(90)
                .status("SCHEDULED").invigilators(new ArrayList<>(List.of(original, partner))).build());
        WithdrawRequest request = withdrawRequestRepository.save(WithdrawRequest.builder()
                .teacherId(original.getId()).sessionId(session.getId()).reason("QA audit rollback")
                .status("PENDING").build());
        assertEquals(0L, approvalAuditRows(request.getId(), session.getId()));

        new TransactionTemplate(withdrawalQaTransactions).executeWithoutResult(tx -> {
            invigilatorDutyService.reviewWithdrawAndReassign(request.getId(), replacement.getId());
            tx.setRollbackOnly();
        });

        assertEquals("PENDING", withdrawRequestRepository.findById(request.getId()).orElseThrow().getStatus());
        assertEquals("SCHEDULED", examSessionRepository.findById(session.getId()).orElseThrow().getStatus());
        assertEquals(0L, approvalAuditRows(request.getId(), session.getId()),
                "A rolled-back withdrawal must not leave a success audit from either writer");

        invigilatorDutyService.reviewWithdrawAndReassign(request.getId(), replacement.getId());
        WithdrawRequest committed = withdrawRequestRepository.findById(request.getId()).orElseThrow();
        assertEquals("APPROVED", committed.getStatus());
        assertEquals(replacement.getId(), committed.getAssignedInvigilatorId());
        assertEquals("ADJUSTED", examSessionRepository.findById(session.getId()).orElseThrow().getStatus());
        assertEquals(1L, approvalAuditRows(request.getId(), session.getId()),
                "Canonical and legacy alias must not write duplicated success audits");
        assertThrows(BusinessException.class, () ->
                invigilatorDutyService.approveWithdrawRequest(request.getId(), replacement.getId(), "qa-officer"));
        assertEquals(1L, approvalAuditRows(request.getId(), session.getId()), "A refused retry must not write audit");
    }

    private long approvalAuditRows(Long requestId, Long sessionId) {
        Long count = withdrawalQaSql.queryForObject("""
                SELECT COUNT(*) FROM audit_logs
                WHERE action = 'APPROVE_WITHDRAW' AND target_entity IN (?, ?, ?)
                """, Long.class, "WithdrawRequest#" + requestId, "ExamSession#" + requestId,
                "ExamSession#" + sessionId);
        return count != null ? count : 0L;
    }


    private void assertAtomicAuditDatabaseIsIsolated() {
        // The standard CI/CD job's MySQL container is disposable and local to its hosted runner.
        // Do not accept arbitrary Actions runners or a replacement datasource.
        if (isHostedMysqlServiceWorkflow(System.getenv())) {
            String jdbcUrl = withdrawalQaSql.execute((ConnectionCallback<String>)
                    connection -> connection.getMetaData().getURL());
            assertTrue(isHostedMysqlServiceConnection(jdbcUrl,
                    withdrawalQaSql.queryForObject("SELECT DATABASE()", String.class),
                    withdrawalQaSql.queryForObject("SELECT @@port", Integer.class),
                    withdrawalQaSql.queryForObject("SELECT @@datadir", String.class)),
                    "Expected the isolated ess_db MySQL workflow service");
            return;
        }

        // Use only a launcher-owned isolated schema, never the application database.
        String expectedSchema = System.getenv("ESS_W56_ATOMIC_SCHEMA");
        String expectedDatadir = System.getenv("ESS_W56_ATOMIC_DATADIR");
        String expectedPort = System.getenv("ESS_W56_ATOMIC_PORT");
        assertNotNull(expectedSchema, "Dedicated synthetic schema must be supplied");
        assertTrue(expectedSchema.matches("ess_(r6|qa|demo|wd)[a-z0-9_]+"), "Not a synthetic ESS schema");
        assertNotNull(expectedDatadir, "Dedicated D scratch datadir must be supplied");
        String datadir = withdrawalQaSql.queryForObject("SELECT @@datadir", String.class);
        assertNotNull(datadir);
        assertTrue(expectedDatadir.replace('\\', '/').toLowerCase(java.util.Locale.ROOT).startsWith("d:/ess-qa-archive/"));
        assertEquals(expectedDatadir.replace('\\', '/').replaceAll("/+$", "").toLowerCase(java.util.Locale.ROOT),
                datadir.replace('\\', '/').replaceAll("/+$", "").toLowerCase(java.util.Locale.ROOT));
        assertNotNull(expectedPort);
        assertEquals(Integer.valueOf(expectedPort), withdrawalQaSql.queryForObject("SELECT @@port", Integer.class));
        assertEquals(expectedSchema, withdrawalQaSql.queryForObject("SELECT DATABASE()", String.class));
    }

    static boolean isHostedMysqlServiceWorkflow(Map<String, String> environment) {
        String repository = environment.get("GITHUB_REPOSITORY");
        String ref = environment.getOrDefault("GITHUB_WORKFLOW_REF", "");
        String name = environment.get("GITHUB_WORKFLOW");
        if (repository == null || repository.isBlank()) {
            return false;
        }
        boolean backendCi = "Backend CI".equals(name)
                && ref.startsWith(repository + "/.github/workflows/backend-ci.yml@");
        boolean backendCd = "Backend CD (Azure App Service & Flyway DB)".equals(name)
                && ref.startsWith(repository + "/.github/workflows/backend-cd.yml@");
        return "true".equals(environment.get("GITHUB_ACTIONS"))
                && "github-hosted".equals(environment.get("RUNNER_ENVIRONMENT"))
                && "Linux".equals(environment.get("RUNNER_OS"))
                && (backendCi || backendCd)
                && "localhost".equals(environment.get("DB_HOST"))
                && "3306".equals(environment.get("DB_PORT"))
                && "ess_db".equals(environment.get("DB_NAME"))
                && !environment.containsKey("DB_URL");
    }

    static boolean isHostedMysqlServiceConnection(String jdbcUrl, String schema, Integer port, String datadir) {
        return jdbcUrl != null
                && jdbcUrl.matches("jdbc:mysql://(?:localhost|127[.]0[.]0[.]1):3306/ess_db(?:[?](?:createDatabaseIfNotExist=true|useSSL=false|serverTimezone=Asia/Ho_Chi_Minh|allowPublicKeyRetrieval=true|characterEncoding=UTF-8)(?:&(?:createDatabaseIfNotExist=true|useSSL=false|serverTimezone=Asia/Ho_Chi_Minh|allowPublicKeyRetrieval=true|characterEncoding=UTF-8))*)?")
                && "ess_db".equals(schema)
                && Integer.valueOf(3306).equals(port)
                && ("/var/lib/mysql/".equals(datadir) || "/var/lib/mysql".equals(datadir));
    }

}
