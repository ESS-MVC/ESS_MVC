package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "spring.mail.host=127.0.0.1", "spring.mail.port=1"})
@EnabledIfEnvironmentVariable(named = "ESS_SHARED61_ATOMIC", matches = "synthetic-33364")
class LifecycleSuccessAtomicDatabaseTest {
    private static final long SCHEDULE_ID = 9201L;
    private static final String ACTOR = "qa61-admin";
    private static final String SCHEMA = "ess_sh61_atomic_test";

    @Autowired JdbcTemplate sql;
    @Autowired EntityManager entityManager;
    @Autowired TransactionTemplate transaction;
    @Autowired ScheduleLifecycleService lifecycle;
    @Autowired ScheduleComparisonService comparison;
    @Autowired ExamScheduleRepository schedules;
    @Autowired ObjectMapper json;

    @DynamicPropertySource
    static void configureOnlyTheDedicatedQaDatabase(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:33364/" + SCHEMA
                + "?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8");
        p.add("spring.datasource.username", () -> "ess_sh61_atomic");
        p.add("spring.datasource.password", () -> required("ESS_SHARED61_PASS"));
    }

    @Test
    void lifecycleAuditSeatingAndOutboxRollBackTogetherAndCommitOnlyOnSuccess() throws Exception {
        assertEquals(SCHEMA, sql.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(33364, sql.queryForObject("SELECT @@port", Integer.class));
        assertEquals(Path.of(required("ESS_SHARED61_DATADIR")).toRealPath(),
                Path.of(sql.queryForObject("SELECT @@datadir", String.class)).toRealPath());
        assertEquals(27, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, Integer.class));
        assertEquals(31, sql.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL",
                Integer.class));
        assertEquals("32", sql.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1",
                String.class));
        assertEquals("APPROVED/0", state());
        assertEquals(0, audit().size());
        assertEquals(0, outbox());
        assertEquals(0, seated());
        assertEquals(0, projectedSeatCount());
        Long actorId = sql.queryForObject("SELECT id FROM users WHERE username=?", Long.class, ACTOR);

        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new UsernamePasswordAuthenticationToken(ACTOR, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(security);
        try {
            assertThrows(FixtureAbort.class, () -> publicationTransaction().executeWithoutResult(ignored -> {
                lifecycle.publishSchedule(SCHEDULE_ID, ACTOR);
                entityManager.flush();
                assertEquals("PUBLISHED/1", state());
                assertEquals(List.of(actorId), audit(), "Success audit must already be in the owning transaction");
                assertEquals(1, seated());
                assertProjectionMatchesThePublishedRegistration();
                assertTrue(outbox() >= 2);
                throw new FixtureAbort();
            }));
            assertEquals("APPROVED/0", state(), "Forced rollback must retain the original state");
            assertEquals(0, audit().size());
            assertEquals(0, outbox());
            assertEquals(0, seated());
            assertEquals(0, projectedSeatCount(), "A rolled-back publication cannot leave a room projection");

            lifecycle.publishSchedule(SCHEDULE_ID, ACTOR);
            assertEquals("PUBLISHED/1", state());
            assertEquals(List.of(actorId), audit(), "One durable business success produces one audit");
            assertEquals(1, seated());
            assertProjectionMatchesThePublishedRegistration();
            assertTrue(outbox() >= 2);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void officialSelectionAuditAndArchiveShareCallerRollbackThenCommitAndReplayAddsNothing() throws Exception {
        assertEquals(SCHEMA, sql.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(33364, sql.queryForObject("SELECT @@port", Integer.class));
        assertEquals(Path.of(required("ESS_SHARED61_DATADIR")).toRealPath(),
                Path.of(sql.queryForObject("SELECT @@datadir", String.class)).toRealPath());
        assertEquals(27, sql.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, Integer.class));
        assertEquals(31, sql.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL",
                Integer.class));
        assertEquals("32", sql.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1",
                String.class));

        String term = "SYNTH-61-OFFICIAL-" + UUID.randomUUID().toString().replace("-", "");
        Long kept = schedules.save(ExamSchedule.builder().academicTerm(term).status("DRAFT").fitnessScore(94).build()).getId();
        Long sibling = schedules.save(ExamSchedule.builder().academicTerm(term).status("DRAFT").fitnessScore(92).build()).getId();
        String target = "ExamSchedule#" + kept;
        Long actorId = sql.queryForObject("SELECT id FROM users WHERE username=?", Long.class, ACTOR);
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new UsernamePasswordAuthenticationToken(ACTOR, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(security);
        try {
            assertEquals("DRAFT", officialTestStatus(sibling));
            assertTrue(officialAudits(target).isEmpty());

            var selectionTransaction = new TransactionTemplate(
                    java.util.Objects.requireNonNull(transaction.getTransactionManager()));
            selectionTransaction.setIsolationLevel(
                    org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            assertThrows(FixtureAbort.class, () -> selectionTransaction.executeWithoutResult(ignored -> {
                assertEquals(List.of(sibling), comparison.selectOfficialSchedule(kept).getArchivedScheduleIds());
                entityManager.flush();
                assertEquals("ARCHIVED", officialTestStatus(sibling));
                assertEquals(1, officialAudits(target).size(),
                        "The selection success audit must exist inside the same owning transaction");
                throw new FixtureAbort();
            }));
            assertEquals("DRAFT", officialTestStatus(kept));
            assertEquals("DRAFT", officialTestStatus(sibling));
            assertTrue(officialAudits(target).isEmpty(), "A caller rollback must not leave an independent success audit");

            var committed = comparison.selectOfficialSchedule(kept);
            assertTrue(committed.isOfficial());
            assertEquals(List.of(sibling), committed.getArchivedScheduleIds());
            assertEquals("ARCHIVED", officialTestStatus(sibling));
            var audits = officialAudits(target);
            assertEquals(1, audits.size());
            var after = json.readTree(audits.getFirst());
            assertEquals(kept.longValue(), after.path("officialScheduleId").asLong());
            assertEquals(term, after.path("academicTerm").asText());
            assertEquals("DRAFT", after.path("status").asText());
            assertEquals(1, after.path("archivedScheduleIds").size());
            assertEquals(sibling.longValue(), after.path("archivedScheduleIds").get(0).asLong());
            assertEquals(List.of(actorId), sql.queryForList("""
                    SELECT user_id FROM audit_logs
                    WHERE action='SELECT_OFFICIAL_SCHEDULE' AND target_entity=?
                    """, Long.class, target));

            assertTrue(comparison.selectOfficialSchedule(kept).getArchivedScheduleIds().isEmpty());
            assertEquals(audits, officialAudits(target), "A no-op replay cannot create a second success audit");
        } finally {
            SecurityContextHolder.clearContext();
            sql.update("DELETE FROM exam_schedules WHERE id IN (?,?) AND academic_term=?", kept, sibling, term);
            // The isolated database audit ledger remains append-only on purpose.
        }
    }

    @Test
    void publicationSeesPublishedSiblingCommittedAfterSnapshotAndLeavesNoSideEffects() throws Exception {
        assertEquals(SCHEMA, sql.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(33364, sql.queryForObject("SELECT @@port", Integer.class));
        assertEquals(Path.of(required("ESS_SHARED61_DATADIR")).toRealPath(),
                Path.of(sql.queryForObject("SELECT @@datadir", String.class)).toRealPath());

        String term = "SYNTH-61-PUBLISH-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        String alias = " " + term.toLowerCase(java.util.Locale.ROOT) + " ";
        Long selected = schedules.save(ExamSchedule.builder().academicTerm(term).status("APPROVED").fitnessScore(50).build()).getId();
        var sibling = new AtomicReference<Long>();
        try {
            assertEquals(409, assertThrows(BusinessException.class, () ->
                    publicationTransaction().executeWithoutResult(ignored -> {
                        assertEquals(0, sql.queryForObject(
                                "SELECT COUNT(*) FROM exam_schedules WHERE academic_term=?", Integer.class, alias));
                        var insert = new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager()));
                        insert.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                        sibling.set(insert.execute(tx -> schedules.saveAndFlush(ExamSchedule.builder()
                                .academicTerm(alias).status("PUBLISHED").fitnessScore(51).isLocked(true).build()).getId()));
                        assertNotNull(sibling.get());
                        assertEquals(0, sql.queryForObject(
                                "SELECT COUNT(*) FROM exam_schedules WHERE id=?", Integer.class, sibling.get()),
                                "The outer consistent-read snapshot must still omit the committed sibling");
                        lifecycle.publishSchedule(selected, ACTOR);
                    })).getCode());
            assertEquals("APPROVED/0", sql.queryForObject(
                    "SELECT CONCAT(status,'/',is_locked) FROM exam_schedules WHERE id=?", String.class, selected));
            assertEquals("PUBLISHED/1", sql.queryForObject(
                    "SELECT CONCAT(status,'/',is_locked) FROM exam_schedules WHERE id=?", String.class, sibling.get()));
            assertEquals(0, sql.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action='PUBLISH_LOCK_SCHEDULE' AND target_entity=?",
                    Integer.class, "ExamSchedule#" + selected));
            assertEquals(0, sql.queryForObject(
                    "SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id=?", Integer.class, selected));
            assertEquals(0, sql.queryForObject(
                    "SELECT COUNT(*) FROM exam_room_students WHERE exam_schedule_id=?", Integer.class, selected));
        } finally {
            if (sibling.get() != null) {
                sql.update("DELETE FROM exam_schedules WHERE id=? AND academic_term=?", sibling.get(), alias);
            }
            sql.update("DELETE FROM exam_schedules WHERE id=? AND academic_term=?", selected, term);
        }
    }

    private TransactionTemplate publicationTransaction() {
        var publish = new TransactionTemplate(Objects.requireNonNull(transaction.getTransactionManager()));
        publish.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return publish;
    }

    private String officialTestStatus(Long id) {
        return sql.queryForObject("SELECT status FROM exam_schedules WHERE id=?", String.class, id);
    }

    private List<String> officialAudits(String target) {
        return sql.queryForList("""
                SELECT after_state_json FROM audit_logs
                WHERE action='SELECT_OFFICIAL_SCHEDULE' AND target_entity=? ORDER BY id
                """, String.class, target);
    }

    private String state() {
        return sql.queryForObject("SELECT CONCAT(status,'/',is_locked) FROM exam_schedules WHERE id=9201", String.class);
    }

    private List<Long> audit() {
        return sql.queryForList("""
                SELECT user_id FROM audit_logs
                WHERE action='PUBLISH_LOCK_SCHEDULE' AND target_entity='ExamSchedule#9201'
                """, Long.class);
    }

    private int seated() {
        return sql.queryForObject("""
                SELECT COUNT(*) FROM student_registrations
                WHERE exam_session_id=9201 AND sbd IS NOT NULL AND sbd<>''
                """, Integer.class);
    }

    private int projectedSeatCount() {
        return sql.queryForObject("""
                SELECT COUNT(*) FROM exam_room_students
                WHERE exam_session_id=9201
                """, Integer.class);
    }

    private void assertProjectionMatchesThePublishedRegistration() {
        assertEquals(1, projectedSeatCount());
        assertEquals(1, sql.queryForObject("""
                SELECT COUNT(*) FROM exam_room_students ers
                JOIN student_registrations sr
                  ON sr.exam_session_id=ers.exam_session_id AND sr.mssv=ers.mssv
                 AND sr.seat_number=ers.seat_number AND sr.sbd=ers.sbd_code
                WHERE ers.exam_session_id=9201 AND ers.exam_schedule_id=9201
                """, Integer.class), "The real room projection must match the persisted registration and parent schedule");
    }

    private int outbox() {
        return sql.queryForObject("SELECT COUNT(*) FROM notification_dispatch_logs WHERE schedule_id=9201", Integer.class);
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing explicit synthetic database gate: " + key);
        }
        return value;
    }

    private static final class FixtureAbort extends RuntimeException {}
}

