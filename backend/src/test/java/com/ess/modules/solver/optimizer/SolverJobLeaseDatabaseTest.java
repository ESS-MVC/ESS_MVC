package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@EnabledIfEnvironmentVariable(named = "ESS_RUN_A59_DB", matches = "true")
class SolverJobLeaseDatabaseTest {
    @Autowired private SolverJobStore store;
    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transaction;
    @Autowired private SolverJobRepository jobRepository;
    @Autowired private ExamScheduleRepository scheduleRepository;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry props) {
        String url = System.getenv("ESS_A59_JDBC");
        String user = System.getenv("ESS_A59_USER");
        String password = System.getenv("ESS_A59_PASSWORD");
        if (url == null || !url.equals("jdbc:mysql://127.0.0.1:33364/ess_rr_solver_test")
                || !"ess_rr_solver".equals(user) || password == null || password.isBlank()) {
            throw new IllegalStateException("A59 DB fixture requires a new named synthetic loopback database");
        }
        props.add("spring.datasource.url", () -> url + "?useSSL=false&allowPublicKeyRetrieval=true");
        props.add("spring.datasource.username", () -> user);
        props.add("spring.datasource.password", () -> password);
        props.add("spring.flyway.enabled", () -> false);
        props.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        props.add("spring.jpa.show-sql", () -> false);
        props.add("spring.sql.init.mode", () -> "never");
        props.add("spring.mail.host", () -> "127.0.0.1");
        props.add("spring.mail.port", () -> 1);
    }

    @Test
    void independentSchedulerInstancesSerializeNormalizedAdmissionAndReleaseConnectionLock() throws Exception {
        String term = id("term");
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var preflight = mock(BottleneckAnalysisService.class);
        when(preflight.analyzeBottlenecks(any())).thenAnswer(ignored -> {
            started.countDown();
            if (!finish.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture worker wait expired");
            return List.of();
        });
        // This test exercises the real DB lease, not catalog persistence. A completed
        // worker nevertheless needs a valid solver workload behind the mocked catalog.
        var candidateWrites = mock(ExamScheduleRepository.class);
        var subjects = mock(SubjectRepository.class);
        var rooms = mock(RoomRepository.class);
        var proctors = mock(InvigilatorRepository.class);
        var subject = Subject.builder().id(21L).subjectCode("LEASE-COURSE").subjectName("Synthetic lease exam")
                .isGeneral(true).examFormat("MULTIPLE_CHOICE").expectedStudents(2).defaultDuration(90).build();
        when(subjects.findAll()).thenReturn(List.of(subject));
        when(rooms.findAll()).thenReturn(List.of(Room.builder().id(4L).roomCode("LEASE-R04")
                .capacity(20).roomType("THEORY").isActive(true).build()));
        when(proctors.findAll()).thenReturn(List.of(leaseProctor(1L), leaseProctor(2L)));
        when(candidateWrites.save(any(ExamSchedule.class))).thenAnswer(call -> call.getArgument(0));
        var nodeOne = node(preflight, candidateWrites, subjects, rooms, proctors);
        var nodeTwo = node(null);
        long acceptedAt = System.nanoTime();
        String job = nodeOne.queueAutoScheduling(request(term));
        System.out.println("A59 native queue admission millis: " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - acceptedAt));
        var future = nodeOne.getJobFuture(job);
        try {
            assertTrue(started.await(8, TimeUnit.SECONDS));
            assertTrue(nodeTwo.isTermLocked("  " + term.toUpperCase(java.util.Locale.ROOT) + "  "));
            BusinessException conflict = assertThrows(BusinessException.class, () ->
                    nodeTwo.queueAutoScheduling(request("  " + term.toUpperCase(java.util.Locale.ROOT) + "  ")));
            assertEquals(409, conflict.getCode());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM solver_jobs WHERE academic_term=?",
                    Integer.class, term));
            try (Connection one = dataSource.getConnection(); Connection two = dataSource.getConnection()) {
                assertNotEquals(scalar(one, "SELECT CONNECTION_ID()"), scalar(two, "SELECT CONNECTION_ID()"));
                assertEquals(store.lockKey(one, term), store.lockKey(two, term.toUpperCase(java.util.Locale.ROOT)));
                try (var sql = two.prepareStatement("SELECT IS_FREE_LOCK(?)")) {
                    sql.setString(1, store.lockKey(one, term));
                    try (var result = sql.executeQuery()) {
                        assertTrue(result.next());
                        assertEquals(1, result.getInt(1), "row lease is live; admission session lock is released");
                    }
                }
            }
            nodeTwo.recoverStaleJobsOnStartup();
            assertEquals("PROCESSING", nodeTwo.getJobStatus(job).getStatus());
        } finally {
            finish.countDown();
            future.get(8, TimeUnit.SECONDS);
        }
        assertEquals("COMPLETED", nodeTwo.getJobStatus(job).getStatus());
        assertFalse(nodeTwo.isTermLocked(term));
        verify(candidateWrites).save(argThat(draft -> "DRAFT".equals(draft.getStatus())
                && draft.getExamSessions().size() == 1
                && subject.getId().equals(draft.getExamSessions().getFirst().getSubject().getId())));
    }

    @Test
    void expiredWorkerCannotCommitItsDraftOrOverwriteSuccessor() {
        String term = id("expired");
        String old = id("old"), next = id("new"), draft = id("stale");
        assertTrue(store.reserve(term, old));
        age(old);
        assertTrue(store.reserve(term, next));
        assertEquals("FAILED", status(old));
        assertEquals("PROCESSING", status(next));

        assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(ignored -> {
            verifyJpaAndJdbcSharePhysicalConnection();
            var schedule = scheduleRepository.saveAndFlush(ExamSchedule.builder().academicTerm(draft)
                    .status("DRAFT").build());
            store.complete(old, "COMPLETED", result(schedule.getId()), 10, null);
        }));
        assertTrue(scheduleRepository.findAllByAcademicTerm(draft).isEmpty());
        assertEquals("FAILED", status(old));
        assertEquals("PROCESSING", status(next));
        assertFalse(store.fail(old, 5, "stale"));
        assertTrue(store.fail(next, 10, "fixture cleanup"));
    }

    @Test
    void aFailureAfterTerminalWriteRollsBackResultAndDraftOnActualJpaConnection() {
        String term = id("rollback"), job = id("tx"), draft = id("draft");
        assertTrue(store.reserve(term, job));
        var seen = assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(ignored -> {
            verifyJpaAndJdbcSharePhysicalConnection();
            var schedule = scheduleRepository.saveAndFlush(ExamSchedule.builder().academicTerm(draft)
                    .status("DRAFT").build());
            store.complete(job, "COMPLETED", result(schedule.getId()), 10, null);
            throw new IllegalStateException("Fixture rollback after terminal write");
        }));
        assertEquals("Fixture rollback after terminal write", seen.getMessage());
        assertEquals("PROCESSING", status(job));
        assertTrue(scheduleRepository.findAllByAcademicTerm(draft).isEmpty());
        assertTrue(store.fail(job, 10, "fixture cleanup"));
    }

    @Test
    void discardingAContaminatedPoolSessionPhysicallyReleasesTheNamedLock() throws Exception {
        String term = id("tainted");
        Connection contaminated = dataSource.getConnection();
        try {
            String key = store.lockKey(contaminated, term);
            long previousId = scalar(contaminated, "SELECT CONNECTION_ID()");
            try (var sql = contaminated.prepareStatement("SELECT GET_LOCK(?,0)")) {
                sql.setString(1, key);
                try (var result = sql.executeQuery()) {
                    assertTrue(result.next());
                    assertEquals(1, result.getInt(1));
                }
            }
            ReflectionTestUtils.invokeMethod(store, "releaseToPoolOrDiscard", contaminated, false);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean free = false;
            while (!free && System.nanoTime() < deadline) {
                try (var check = dataSource.getConnection(); var sql = check.prepareStatement("SELECT IS_FREE_LOCK(?)")) {
                    assertNotEquals(previousId, scalar(check, "SELECT CONNECTION_ID()"));
                    sql.setString(1, key);
                    try (var result = sql.executeQuery()) {
                        assertTrue(result.next());
                        free = result.getInt(1) == 1;
                    }
                }
                if (!free) Thread.sleep(25);
            }
            assertTrue(free, "pool must discard the physical session, not recycle its application lock");
        } finally {
            if (!contaminated.isClosed()) ReflectionTestUtils.invokeMethod(
                    store, "releaseToPoolOrDiscard", contaminated, false);
        }
    }

    @Test
    void recoveryKeepsLiveLeaseButExpiresAgedWorkAndAllowsReadmission() {
        String liveTerm = id("live"), oldTerm = id("aged");
        String live = id("live-job"), old = id("aged-job"), next = id("next-job");
        assertTrue(store.reserve(liveTerm, live));
        assertTrue(store.reserve(oldTerm, old));
        age(old);

        node(null).recoverStaleJobsOnStartup();

        assertEquals("PROCESSING", status(live));
        assertEquals("FAILED", status(old));
        assertTrue(store.reserve(oldTerm, next));
        assertTrue(store.fail(live, 10, "fixture cleanup"));
        assertTrue(store.fail(next, 10, "fixture cleanup"));
    }

    private void verifyJpaAndJdbcSharePhysicalConnection() {
        Number jpa = (Number) entityManager.createNativeQuery("SELECT CONNECTION_ID()").getSingleResult();
        Long sql = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
        assertEquals(jpa.longValue(), sql);
    }

    private Invigilator leaseProctor(long id) {
        return Invigilator.builder().id(id).teacherCode("LEASE-QA-" + id).facultyId(1L).departmentId(1L)
                .maxDutySlots(8).isActive(true).build();
    }

    private ScheduleOptimizationService node(BottleneckAnalysisService preflight) {
        return node(preflight, mock(ExamScheduleRepository.class), mock(SubjectRepository.class),
                mock(RoomRepository.class), mock(InvigilatorRepository.class));
    }

    private ScheduleOptimizationService node(BottleneckAnalysisService preflight, ExamScheduleRepository candidateWrites,
            SubjectRepository subjects, RoomRepository rooms, InvigilatorRepository proctors) {
        var node = new ScheduleOptimizationService(candidateWrites,
                mock(ExamSessionRepository.class), rooms, subjects,
                proctors, new HardConstraintValidator(), mock(SubjectClusteringService.class));
        node.setSolverJobStore(store);
        node.setSolverJobRepository(jobRepository);
        node.setTransactionTemplate(transaction);
        if (preflight != null) ReflectionTestUtils.setField(node, "bottleneckAnalysisService", preflight);
        return node;
    }

    private ScheduleRequestDTO request(String term) {
        var date = LocalDate.of(2027, 1, 4);
        return ScheduleRequestDTO.builder().academicTerm(term).startDate(date).endDate(date).build();
    }

    private void age(String job) {
        assertEquals(1, jdbc.update("UPDATE solver_jobs SET started_at=DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 10 MINUTE)"
                + " WHERE job_id=?", job));
    }

    private String status(String job) {
        return jdbc.queryForObject("SELECT status FROM solver_jobs WHERE job_id=?", String.class, job);
    }

    private AlgorithmResultDTO result(Long scheduleId) {
        return AlgorithmResultDTO.builder().scheduleId(scheduleId).build();
    }

    private long scalar(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }

    private String id(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 12);
    }
}
