package com.ess.modules.auth.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.OptionalLong;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Short, shared database transactions; never called while password verification or user-counter work runs. */
@Service
public class LoginIpAttemptService {
    private final JdbcTemplate jdbc;
    private final int maxFailures;
    private final int windowMinutes;
    private final int blockMinutes;

    public LoginIpAttemptService(JdbcTemplate jdbc,
            @Value("${app.auth.login-ip.max-failures:20}") int maxFailures,
            @Value("${app.auth.login-ip.window-minutes:10}") int windowMinutes,
            @Value("${app.auth.login-ip.block-minutes:5}") int blockMinutes) {
        if (maxFailures < 1 || maxFailures > 10_000 || windowMinutes < 1 || windowMinutes > 60
                || blockMinutes < 1 || blockMinutes > 60) {
            throw new IllegalArgumentException("Invalid login IP policy");
        }
        this.jdbc = jdbc;
        this.maxFailures = maxFailures;
        this.windowMinutes = windowMinutes;
        this.blockMinutes = blockMinutes;
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public OptionalLong retryAfter(byte[] address) {
        return jdbc.query("""
                SELECT blocked_until, UTC_TIMESTAMP(6) AS clock
                FROM login_ip_attempts WHERE peer_address = ?
                """, (rs, n) -> retrySeconds(rs.getObject("blocked_until", LocalDateTime.class),
                        rs.getObject("clock", LocalDateTime.class)), address)
                .stream().findFirst().orElseGet(OptionalLong::empty);
    }

    /** Commit the new count before AuthService returns any authentication error. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public OptionalLong recordFailure(byte[] address) {
        PeerState previous = lockRow(address);
        OptionalLong active = retrySeconds(previous.blockedUntil(), previous.now());
        if (active.isPresent()) return active; // Rejected traffic never extends a block.

        boolean reset = previous.failures() == 0 || previous.blockedUntil() != null
                || !previous.now().isBefore(previous.windowStarted().plusMinutes(windowMinutes));
        LocalDateTime start = reset ? previous.now() : previous.windowStarted();
        int failures = reset ? 1 : previous.failures() + 1;
        LocalDateTime blocked = failures >= maxFailures ? previous.now().plusMinutes(blockMinutes) : null;
        LocalDateTime expiry = blocked == null ? start.plusMinutes(windowMinutes) : blocked;
        jdbc.update("""
                UPDATE login_ip_attempts SET failure_count = ?, window_started_at = ?, blocked_until = ?, expires_at = ?
                WHERE peer_address = ?
                """, failures, start, blocked, expiry, address);
        return retrySeconds(blocked, previous.now());
    }

    /** Lock order: this peer row precedes the user row in the existing session-issuance transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireAllowedForIssuance(byte[] address) {
        PeerState state = lockRow(address);
        retrySeconds(state.blockedUntil(), state.now()).ifPresent(retry -> {
            throw new LoginIpThrottledException(retry);
        });
    }

    @Scheduled(fixedDelayString = "PT1M")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int purgeExpired() {
        return jdbc.update("""
                DELETE FROM login_ip_attempts WHERE expires_at <= UTC_TIMESTAMP(6)
                ORDER BY expires_at LIMIT 1000
                """);
    }

    private PeerState lockRow(byte[] address) {
        // Upsert also serializes the previously unseen peer case on its binary primary key.
        jdbc.update("""
                INSERT INTO login_ip_attempts(peer_address, failure_count, window_started_at, expires_at)
                VALUES (?, 0, UTC_TIMESTAMP(6), TIMESTAMPADD(MINUTE, ?, UTC_TIMESTAMP(6)))
                ON DUPLICATE KEY UPDATE peer_address = peer_address
                """, address, windowMinutes);
        // This second statement sees database UTC after any wait for the row, not the request's start time.
        return jdbc.queryForObject("""
                SELECT failure_count, window_started_at, blocked_until, UTC_TIMESTAMP(6) AS clock
                FROM login_ip_attempts WHERE peer_address = ? FOR UPDATE
                """, (rs, n) -> new PeerState(rs.getInt("failure_count"),
                        rs.getObject("window_started_at", LocalDateTime.class),
                        rs.getObject("blocked_until", LocalDateTime.class),
                        rs.getObject("clock", LocalDateTime.class)), address);
    }

    static OptionalLong retrySeconds(LocalDateTime until, LocalDateTime now) {
        if (until == null || !now.isBefore(until)) return OptionalLong.empty();
        Duration remaining = Duration.between(now, until);
        return OptionalLong.of(remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1));
    }

    private record PeerState(int failures, LocalDateTime windowStarted, LocalDateTime blockedUntil, LocalDateTime now) {}
}
