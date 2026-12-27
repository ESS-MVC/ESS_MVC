package com.ess.modules.auth.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "ESS_A_ACCOUNT_ORACLE", matches = "sandbox-33364")
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({LoginAttemptService.class, AuthSessionService.class, AuthSessionRestoreGate.class, LoginIpAttemptService.class,
        com.ess.config.JwtTokenProvider.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AccountLockoutConcurrentDatabaseTest {
    private static final String USER = "qa-auth-62";
    private static final String EMAIL = "qa-auth-62@example.test";

    @Autowired JdbcTemplate jdbc;
    @Autowired LoginAttemptService attempts;

    @DynamicPropertySource
    static void useOnlyIsolatedAccountDatabase(DynamicPropertyRegistry properties) {
        String schema = required("ESS_A_ACCOUNT_SCHEMA");
        String account = required("ESS_A_ACCOUNT_DB_USER");
        if (!schema.matches("ess_[a-z0-9_]+_account_test") || !schema.equals(account + "_test")) {
            throw new IllegalStateException("Expected dedicated synthetic account QA schema and account");
        }
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:33364/" + schema
                + "?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8");
        properties.add("spring.datasource.username", () -> account);
        properties.add("spring.datasource.password", () -> required("ESS_A_ACCOUNT_DB_PASSWORD"));
    }

    @Test
    void concurrentFailureEventsShareOneDurableCounterAndDoNotExtendTheLock() throws Exception {
        assertEquals(required("ESS_A_ACCOUNT_SCHEMA"), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(33364, jdbc.queryForObject("SELECT @@port", Integer.class));
        assertEquals(Path.of(required("ESS_A_ACCOUNT_DATADIR")).toRealPath(),
                Path.of(jdbc.queryForObject("SELECT @@datadir", String.class)).toRealPath());
        assertEquals(27, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, Integer.class));
        assertEquals(31, jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success=1 AND version IS NOT NULL",
                Integer.class));
        assertEquals("32", jdbc.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1",
                String.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class),
                "This test requires a fresh synthetic schema, not existing user records");
        assertEquals(1, jdbc.update("""
                INSERT INTO users(username,password_hash,full_name,email,role_id)
                VALUES (?, 'synthetic-no-password', 'Synthetic QA fixture', ?,
                         (SELECT id FROM roles WHERE role_name='ROLE_ADMIN'))
                """, USER, EMAIL));
        Long userId = jdbc.queryForObject("SELECT id FROM users WHERE username=?", Long.class, USER);
        assertEquals(1, jdbc.update("""
                INSERT INTO auth_sessions (id,user_id,refresh_token_sha256,expires_at)
                VALUES (?, ?, REPEAT('0',64), DATE_ADD(UTC_TIMESTAMP(),INTERVAL 1 DAY))
                """, java.util.UUID.randomUUID().toString(), userId));

        var before = LocalDateTime.now();
        var start = new CyclicBarrier(5);
        List<String> aliases = List.of(USER, EMAIL, USER.toUpperCase(Locale.ROOT), EMAIL, USER);
        try (var pool = Executors.newFixedThreadPool(5)) {
            List<Future<?>> calls = new ArrayList<>();
            for (String alias : aliases) {
                calls.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    attempts.loginFailed(alias);
                    return null;
                }));
            }
            for (var call : calls) {
                call.get(15, TimeUnit.SECONDS);
            }
        }
        var after = LocalDateTime.now();
        assertEquals(5, failedAttempts());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Integer.class, userId));
        assertTrue(attempts.isBlocked(EMAIL));
        var firstLock = lockDeadline();
        assertNotNull(firstLock);
        assertFalse(firstLock.isBefore(before.plusMinutes(15).minusSeconds(2)));
        assertFalse(firstLock.isAfter(after.plusMinutes(15).plusSeconds(2)));

        attempts.loginFailed(USER);
        assertEquals(5, failedAttempts());
        assertEquals(firstLock, lockDeadline());

        // Simulated clock passage by changing only the intentionally synthetic test row.
        assertEquals(1, jdbc.update("UPDATE users SET locked_until=? WHERE username=?",
                Timestamp.valueOf(LocalDateTime.now().minusSeconds(1)), USER));
        assertFalse(attempts.isBlocked(USER));
        assertEquals(0, failedAttempts());
        assertNull(lockDeadline());
        attempts.loginFailed(EMAIL);
        assertEquals(1, failedAttempts());
    }

    private int failedAttempts() {
        return jdbc.queryForObject("SELECT failed_attempts FROM users WHERE username=?", Integer.class, USER);
    }

    private LocalDateTime lockDeadline() {
        Timestamp value = jdbc.queryForObject("SELECT locked_until FROM users WHERE username=?", Timestamp.class, USER);
        return value == null ? null : value.toLocalDateTime();
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing opt-in parameter: " + key);
        return value;
    }
}

