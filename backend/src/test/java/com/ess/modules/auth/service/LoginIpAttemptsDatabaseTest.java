package com.ess.modules.auth.service;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "ESS_IP_ATTEMPT_ORACLE", matches = "isolated-r20")
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(LoginIpAttemptService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LoginIpAttemptsDatabaseTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired LoginIpAttemptService attempts;
    @Autowired PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void useOnlyIsolatedDatabase(DynamicPropertyRegistry properties) {
        String schema = needed("ESS_IP_ORACLE_SCHEMA");
        String port = needed("ESS_IP_ORACLE_PORT");
        String user = needed("ESS_IP_ORACLE_USER");
        if (!schema.matches("ess_[a-z0-9_]+_ip_test") || !user.matches("ess_[a-z0-9_]+")
                || !schema.startsWith(user + "_") || !port.matches("33[1-9][0-9]{2}")) {
            throw new IllegalStateException("Expected a dedicated localhost QA schema, account and port");
        }
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + schema
                + "?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8");
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> needed("ESS_IP_ORACLE_PASSWORD"));
    }

    @Test
    void defaultPolicySharesCounterAcrossTransactionsAndReleasesAnExpiredPeer() throws Exception {
        assertEquals(needed("ESS_IP_ORACLE_SCHEMA"), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(Integer.parseInt(needed("ESS_IP_ORACLE_PORT")), jdbc.queryForObject("SELECT @@port", Integer.class));
        Path explicit = Path.of(needed("ESS_IP_ORACLE_DATADIR")).toRealPath();
        assertTrue(explicit.toString().startsWith("D:\\ESS-QA-Archive\\"));
        assertEquals(explicit, Path.of(jdbc.queryForObject("SELECT @@datadir", String.class)).toRealPath());
        assertEquals(27, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM login_ip_attempts", Integer.class));
        byte[] shared = LoginPeerAddress.parse("192.0.2.44").orElseThrow();
        byte[] other = LoginPeerAddress.parse("2001:db8::55").orElseThrow();

        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(6)) {
            var results = new ArrayList<Future<OptionalLong>>();
            for (int index = 0; index < 24; index++) {
                results.add(workers.submit(() -> {
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("QA barrier timed out");
                    return attempts.recordFailure(shared);
                }));
            }
            start.countDown();
            int unblocked = 0;
            for (var result : results) if (result.get(15, TimeUnit.SECONDS).isEmpty()) unblocked++;
            // Failures 1..19 count, number 20 creates the lock, and four more do not increment.
            assertEquals(19, unblocked);
        }

        assertEquals(20, count(shared));
        assertTrue(attempts.retryAfter(shared).isPresent());
        assertTrue(attempts.retryAfter(other).isEmpty());
        var deadline = blockedUntil(shared);
        assertTrue(attempts.recordFailure(shared).isPresent());
        assertEquals(deadline, blockedUntil(shared));
        assertEquals(20, count(shared));

        var gate = new TransactionTemplate(transactionManager);
        assertThrows(LoginIpThrottledException.class,
                () -> gate.executeWithoutResult(t -> attempts.requireAllowedForIssuance(shared)));
        gate.executeWithoutResult(t -> attempts.requireAllowedForIssuance(other));
        assertEquals(0, count(other));
        assertEquals(1, jdbc.update("""
                UPDATE login_ip_attempts SET window_started_at=TIMESTAMPADD(MINUTE,-2,UTC_TIMESTAMP(6))
                WHERE peer_address=?
                """, other));
        assertTrue(attempts.recordFailure(other).isEmpty());
        assertEquals(1, count(other));
        assertEquals(10, jdbc.queryForObject("""
                SELECT TIMESTAMPDIFF(MINUTE,window_started_at,expires_at)
                FROM login_ip_attempts WHERE peer_address=?
                """, Integer.class, other));
        assertTrue(jdbc.queryForObject("""
                SELECT TIMESTAMPDIFF(SECOND,window_started_at,UTC_TIMESTAMP(6))
                FROM login_ip_attempts WHERE peer_address=?
                """, Integer.class, other) < 5);

        // Move only the explicitly isolated synthetic fixture through the time boundary.
        assertEquals(1, jdbc.update("""
                UPDATE login_ip_attempts SET blocked_until=TIMESTAMPADD(SECOND,-1,UTC_TIMESTAMP(6)),
                  expires_at=TIMESTAMPADD(SECOND,-1,UTC_TIMESTAMP(6)) WHERE peer_address=?
                """, shared));
        assertTrue(attempts.retryAfter(shared).isEmpty());
        gate.executeWithoutResult(t -> attempts.requireAllowedForIssuance(shared));
        assertTrue(attempts.recordFailure(shared).isEmpty());
        assertEquals(1, count(shared));
        assertNull(blockedUntil(shared));

        gate.executeWithoutResult(t -> {
            assertEquals(1, jdbc.update("""
                    UPDATE login_ip_attempts SET expires_at=TIMESTAMPADD(SECOND,-1,UTC_TIMESTAMP(6))
                    WHERE peer_address=?
                    """, other));
            assertEquals(1, attempts.purgeExpired());
        });
        assertEquals(1, count(shared));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM login_ip_attempts WHERE peer_address=?",
                Integer.class, other));
    }

    private int count(byte[] address) {
        return jdbc.queryForObject("SELECT failure_count FROM login_ip_attempts WHERE peer_address=?",
                Integer.class, address);
    }

    private LocalDateTime blockedUntil(byte[] address) {
        return jdbc.queryForObject("SELECT blocked_until FROM login_ip_attempts WHERE peer_address=?",
                (rs, index) -> rs.getObject(1, LocalDateTime.class), address);
    }

    private static String needed(String name) {
        var value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing QA requirement " + name);
        return value;
    }
}
