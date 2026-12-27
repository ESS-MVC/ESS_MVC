package com.ess.modules.auth.service;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoginIpPolicyTest {
    @Test
    void canonicalizesIpv4AndIpv6WithoutTreatingDifferentPeersAsOne() {
        assertArrayEquals(key("127.0.0.1"), key("::ffff:127.0.0.1"));
        assertArrayEquals(key("127.0.0.1"), key("0:0:0:0:0:ffff:7f00:1"));
        assertArrayEquals(key("2001:db8::42"), key("2001:0DB8:0:0:0:0:0:0042"));
        assertFalse(java.util.Arrays.equals(key("127.0.0.1"), key("127.0.0.2")));
        assertFalse(java.util.Arrays.equals(key("127.0.0.1"), key("::1")));
    }

    @Test
    void rejectsNonLiteralAndAmbiguousValues() {
        for (String invalid : new String[] {
                "", "localhost", "127.0.0.1, 192.0.2.10", "127.0.0.1:80", "127.000.0.1",
                "127.0.0.256", " 127.0.0.1", "１２７.0.0.1", "2001:db8::2::3", "2001:db8:::3",
                "1:2:3:4:5:6:7:8::", "1:2:3:4:5:6:7:8:9", "[::1]", "fe80::1%1",
                "1:2:3:4:5:6:7:192.0.2.10"}) {
            assertTrue(LoginPeerAddress.parse(invalid).isEmpty(), invalid);
        }
        assertTrue(LoginPeerAddress.parse(null).isEmpty());
    }

    @Test
    void retryAfterRoundsUpAndExpiresExactlyAtTheDeadline() {
        var now = LocalDateTime.of(2026, 12, 22, 10, 0);
        assertEquals(1, LoginIpAttemptService.retrySeconds(now.plusNanos(1), now).orElseThrow());
        assertEquals(301, LoginIpAttemptService.retrySeconds(now.plusSeconds(300).plusNanos(1), now).orElseThrow());
        assertTrue(LoginIpAttemptService.retrySeconds(now, now).isEmpty());
        assertTrue(LoginIpAttemptService.retrySeconds(now.minusNanos(1), now).isEmpty());
        assertTrue(LoginIpAttemptService.retrySeconds(null, now).isEmpty());
    }

    private static byte[] key(String raw) {
        return LoginPeerAddress.parse(raw).orElseThrow();
    }
}
