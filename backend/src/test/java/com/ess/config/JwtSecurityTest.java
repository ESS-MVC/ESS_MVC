package com.ess.config;

import com.ess.modules.auth.entity.AuthSession;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtSecurityTest {
    private JwtTokenProvider tokenProvider;
    private JwtAuthenticationFilter filter;
    private AuthSessionRepository sessions;
    private String sid;
    private Instant now;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider();
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        ReflectionTestUtils.setField(tokenProvider, "jwtSecret", Base64.getEncoder().encodeToString(key));
        ReflectionTestUtils.setField(tokenProvider, "jwtExpirationMs", 3600000L);
        ReflectionTestUtils.setField(tokenProvider, "jwtRefreshExpirationMs", 604800000L);
        sessions = mock(AuthSessionRepository.class);
        filter = new JwtAuthenticationFilter(new AuthSessionService(mock(UserRepository.class),
                sessions, tokenProvider, new AuthSessionRestoreGate(),
                mock(com.ess.modules.auth.service.LoginIpAttemptService.class)));
        sid = UUID.randomUUID().toString();
        now = Instant.now();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void accessAndRefreshTokensCarryDistinctTokenTypesForOneSession() {
        String access = access("ROLE_ADMIN");
        String refresh = tokenProvider.generateSessionRefreshToken("admin", sid, now, now.plusSeconds(300));
        assertEquals("access", tokenProvider.getTokenType(access));
        assertEquals("refresh", tokenProvider.getTokenType(refresh));
        assertEquals(sid, tokenProvider.readSessionClaims(access).orElseThrow().sessionId());
        assertEquals(sid, tokenProvider.readSessionClaims(refresh).orElseThrow().sessionId());
    }

    @Test
    void filterRejectsRefreshTokenAsBearerCredential() throws Exception {
        doFilter(tokenProvider.generateSessionRefreshToken("admin", sid, now, now.plusSeconds(300)));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(sessions);
    }

    @Test
    void filterAuthenticatesAnActiveMatchingSessionAndDatabaseRole() throws Exception {
        var user = User.builder().username("admin").role(new Role(1L, "EXAM_OFFICER")).build();
        when(sessions.findActiveCandidate(sid)).thenReturn(Optional.of(AuthSession.builder().id(sid)
                .user(user).expiresAt(LocalDateTime.ofInstant(now.plusSeconds(900), ZoneOffset.UTC)).build()));
        doFilter(access("EXAM_OFFICER"));
        assertEquals("admin", SecurityContextHolder.getContext().getAuthentication().getName());
        assertTrue(SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_EXAM_OFFICER")));
    }

    @Test
    void filterRejectsARevokedSession() throws Exception {
        doFilter(access("ROLE_ADMIN"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(sessions).findActiveCandidate(sid);
    }

    @Test
    void filterRejectsPriorStatelessTokenWithoutDatabaseFallback() throws Exception {
        doFilter(tokenProvider.generateAccessToken("admin", "ROLE_ADMIN", "Admin"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(sessions);
    }

    @Test
    void databaseUnavailabilityDoesNotAuthorizeRequest() throws Exception {
        when(sessions.findActiveCandidate(sid)).thenThrow(new DataAccessResourceFailureException("fixture offline"));
        doFilter(access("ROLE_ADMIN"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    private String access(String role) {
        return tokenProvider.generateSessionAccessToken("admin", role, "Admin", sid, now, now.plusSeconds(300));
    }

    private void doFilter(String token) throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }
}
