package com.ess.modules.auth.service;

import com.ess.config.JwtTokenProvider;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.AuthSession;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    @Mock private UserRepository users;
    @Mock private AuthSessionRepository repo;
    @Mock private PasswordEncoder encoder;
    @Mock private LoginAttemptService attempts;
    private JwtTokenProvider tokens;
    private AuthService auth;
    private AuthSessionService sessions;
    private User user;

    @BeforeEach
    void setUp() {
        tokens = new JwtTokenProvider();
        byte[] ephemeralKey = new byte[32];
        new java.security.SecureRandom().nextBytes(ephemeralKey);
        ReflectionTestUtils.setField(tokens, "jwtSecret", Base64.getEncoder().encodeToString(ephemeralKey));
        ReflectionTestUtils.setField(tokens, "jwtExpirationMs", 3600000L);
        ReflectionTestUtils.setField(tokens, "jwtRefreshExpirationMs", 604800000L);
        var gate = new AuthSessionRestoreGate();
        var ipAttempts = mock(LoginIpAttemptService.class);
        sessions = new AuthSessionService(users, repo, tokens, gate, ipAttempts);
        auth = new AuthService(users, encoder, attempts, sessions, gate, ipAttempts);
        user = User.builder().id(1L).username("synthetic-admin").passwordHash("verified-hash")
                .fullName("Synthetic Admin").email("qa-auth@example.test")
                .role(new Role(1L, "ROLE_ADMIN")).build();
    }

    @Test
    void successfulLoginReturnsSameEnvelopeAndPersistsAnOpaqueRefreshDigest() {
        when(users.findByUsernameOrEmail(user.getUsername())).thenReturn(Optional.of(user));
        when(encoder.matches("synthetic-input", user.getPasswordHash())).thenReturn(true);
        user.setFailedAttempts(2);
        var issuing = issueThroughLogin();
        assertNotNull(issuing.access());
        assertNotNull(issuing.refresh());
        assertEquals("Bearer", issuing.dto().getTokenType());
        assertEquals(3600L, issuing.dto().getExpiresIn());
        assertEquals("ROLE_ADMIN", issuing.dto().getRole());
        assertEquals(issuing.row().getId(), tokens.readSessionClaims(issuing.access()).orElseThrow().sessionId());
        assertEquals(issuing.row().getId(), tokens.readSessionClaims(issuing.refresh()).orElseThrow().sessionId());
        assertNotEquals(issuing.refresh(), issuing.row().getRefreshTokenSha256());
        assertEquals(64, issuing.row().getRefreshTokenSha256().length());
        assertEquals(0, user.getFailedAttempts());
    }

    @Test
    void wrongPasswordCountsFailureWithoutIssuing() {
        when(users.findByUsernameOrEmail(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class,
                () -> auth.authenticateUser(new LoginDTO(user.getUsername(), "wrong-fixture-password")));
        verify(attempts).loginFailedById(user.getId());
        verify(attempts, never()).loginFailed(user.getUsername());
        verifyNoInteractions(repo);
    }

    @Test
    void overlengthUtf8LoginCannotUseBcryptTruncatedPrefixAndCountsTheFailure() {
        when(users.findByUsernameOrEmail(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class,
                () -> auth.authenticateUser(new LoginDTO(user.getUsername(), "€".repeat(25))));
        verifyNoInteractions(encoder, repo);
        verify(attempts).loginFailedById(user.getId());
    }

    @Test
    void nonexistentAccountRemainsGenericAndRecordsAttempt() {
        assertThrows(BadCredentialsException.class,
                () -> auth.authenticateUser(new LoginDTO("missing-user", "not-a-real-password")));
        verify(attempts).loginFailed("missing-user");
        verifyNoInteractions(repo);
    }

    @Test
    void lockedLoginRefusesBeforeAccountLookup() {
        when(attempts.isBlocked(user.getUsername())).thenReturn(true);
        when(attempts.getRemainingLockMinutes(user.getUsername())).thenReturn(14L);
        assertThrows(LockedException.class,
                () -> auth.authenticateUser(new LoginDTO(user.getUsername(), "synthetic-input")));
        verifyNoInteractions(users, repo);
    }

    @Test
    void unsupportedAuthoritativeRoleCannotIssueOrResetAccountAttempts() {
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        user.setFailedAttempts(2);
        for (String role : java.util.Arrays.asList("ROLE_UNKNOWN", "ROLE_TEACHER ", "teacher", "", null)) {
            user.setRole(new Role(100L, role));
            assertThrows(BadCredentialsException.class,
                    () -> sessions.issueForLogin(user.getId(), user.getPasswordHash()));
            assertEquals(2, user.getFailedAttempts(), "Rejected role cannot reset account attempts");
        }
        user.setRole(null);
        assertThrows(BadCredentialsException.class,
                () -> sessions.issueForLogin(user.getId(), user.getPasswordHash()));
        verifyNoInteractions(repo);
    }

    @Test
    void unsupportedRoleCannotRefreshOrAuthenticateEvenMatchingSignedLegacyClaim() {
        var old = issueDirect();
        user.setRole(new Role(100L, "ROLE_UNKNOWN"));
        String digestBefore = old.row().getRefreshTokenSha256();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        when(repo.findForUpdate(old.row().getId(), user.getId())).thenReturn(Optional.of(old.row()));
        assertThrows(BadCredentialsException.class, () -> auth.refreshAccessToken(old.refresh()));
        assertEquals(digestBefore, old.row().getRefreshTokenSha256());
        var now = Instant.now();
        String legacyAccess = tokens.generateSessionAccessToken(user.getUsername(), "ROLE_UNKNOWN",
                user.getFullName(), old.row().getId(), now, now.plusSeconds(60));
        when(repo.findActiveCandidate(old.row().getId())).thenReturn(Optional.of(old.row()));
        assertTrue(sessions.authenticateAccess(legacyAccess).isEmpty());
        assertTrue(sessions.authenticateAccess(old.access()).isEmpty());
    }

    @Test
    void refreshRotatesOnSameSessionAndOldRefreshCanNoLongerWin() {
        var old = issueDirect();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        when(repo.findForUpdate(old.row().getId(), user.getId())).thenReturn(Optional.of(old.row()));
        var next = auth.refreshAccessToken(old.refresh());
        assertNotNull(next.getAccessToken());
        assertNotEquals(old.access(), next.getAccessToken());
        assertNotEquals(old.refresh(), next.getRefreshToken());
        assertEquals(old.row().getId(), tokens.readSessionClaims(next.getRefreshToken()).orElseThrow().sessionId());
        assertEquals(tokens.getExpirationDateFromToken(old.refresh()), tokens.getExpirationDateFromToken(next.getRefreshToken()));
        assertThrows(BadCredentialsException.class, () -> auth.refreshAccessToken(old.refresh()));
    }

    @Test
    void invalidRefreshIsRejected() {
        assertThrows(BadCredentialsException.class, () -> auth.refreshAccessToken("invalid-fixture-token"));
        verifyNoInteractions(users, repo);
    }

    @Test
    void accessCannotRefresh() {
        var created = issueDirect();
        assertThrows(BadCredentialsException.class, () -> auth.refreshAccessToken(created.access()));
        verify(users, never()).findByUsernameForUpdate(anyString());
    }

    @Test
    void lockedUserCannotRefreshEvenWithSignedCredential() {
        var created = issueDirect();
        user.setLocked(true);
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(LockedException.class, () -> auth.refreshAccessToken(created.refresh()));
        verify(repo, never()).findForUpdate(anyString(), anyLong());
    }

    @Test
    void missingDatabaseSessionCannotRefresh() {
        var created = issueDirect();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class, () -> auth.refreshAccessToken(created.refresh()));
    }

    @Test
    void accessOnlyLogoutRevokesTheWholeSession() {
        var created = issueDirect();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        when(repo.findForUpdate(created.row().getId(), user.getId())).thenReturn(Optional.of(created.row()));
        auth.logout("Bearer " + created.access(), null);
        verify(repo).delete(created.row());
    }

    @Test
    void logoutWithBothCredentialsRevokesExactlyOneMatchingSession() {
        var created = issueDirect();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        when(repo.findForUpdate(created.row().getId(), user.getId())).thenReturn(Optional.of(created.row()));
        var now = Instant.now();
        String other = tokens.generateSessionRefreshToken(user.getUsername(), UUID.randomUUID().toString(),
                now, now.plusSeconds(300));
        auth.logout("Bearer " + created.access(), other);
        verify(repo, times(1)).delete(created.row());
        verify(repo, times(1)).findForUpdate(anyString(), eq(user.getId()));
    }

    @Test
    void refreshOnlyLogoutRevokesTheCurrentSession() {
        var created = issueDirect();
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        when(repo.findForUpdate(created.row().getId(), user.getId())).thenReturn(Optional.of(created.row()));
        auth.logout(null, created.refresh());
        verify(repo).delete(created.row());
    }

    @Test
    void absentCredentialLogoutIsIdempotent() {
        auth.logout(null, "   ");
        verifyNoInteractions(users, repo);
    }

    @Test
    void passwordChangeBetweenVerificationAndIssuanceDoesNotCreateSession() {
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        user.setFailedAttempts(2);
        assertThrows(BadCredentialsException.class, () -> sessions.issueForLogin(user.getId(), "previous-hash"));
        assertEquals(2, user.getFailedAttempts());
        verifyNoInteractions(repo);
    }

    @Test
    void administrativeLockUnderIssuanceTransactionDoesNotResetAttemptsOrIssue() {
        user.setLocked(true);
        user.setFailedAttempts(2);
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        assertThrows(LockedException.class, () -> sessions.issueForLogin(user.getId(), user.getPasswordHash()));
        assertTrue(user.isLocked());
        assertEquals(2, user.getFailedAttempts());
        verifyNoInteractions(repo);
    }

    private Created issueDirect() {
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        return captured(sessions.issueForLogin(user.getId(), user.getPasswordHash()));
    }

    private Created issueThroughLogin() {
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        return captured(auth.authenticateUser(new LoginDTO(user.getUsername(), "synthetic-input")));
    }

    private Created captured(TokenDTO dto) {
        var row = ArgumentCaptor.forClass(AuthSession.class);
        verify(repo).save(row.capture());
        return new Created(dto, row.getValue());
    }

    private record Created(TokenDTO dto, AuthSession row) {
        String access() { return dto.getAccessToken(); }
        String refresh() { return dto.getRefreshToken(); }
    }

    @Test void restoredReservedNamespaceCannotIssueRefreshOrAuthenticateInProductionButLogoutStillWorks() {
        user.setUsername("admin"); // production-reserved identity, not the demo secret.
        var old=issueDirect();     // QA retains historically allowed behavior.
        var environment=new org.springframework.mock.env.MockEnvironment();
        environment.setActiveProfiles("production");
        sessions.configureProductionAccountPolicy(environment);
        assertThrows(BadCredentialsException.class,()->sessions.issueForLogin(user.getId(),user.getPasswordHash()));
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class,()->auth.refreshAccessToken(old.refresh()));
        when(repo.findActiveCandidate(old.row().getId())).thenReturn(Optional.of(old.row()));
        assertTrue(sessions.authenticateAccess(old.access()).isEmpty());
        when(repo.findForUpdate(old.row().getId(),user.getId())).thenReturn(Optional.of(old.row()));
        sessions.logout("Bearer "+old.access(),null);
        verify(repo).delete(old.row());
    }

    @Test void productionCrossColumnReservedAliasIsIneligible() {
        user.setEmail("admin"); // stored e-mail cross-column alias matching reserved username.
        var environment=new org.springframework.mock.env.MockEnvironment();
        environment.setActiveProfiles("production");
        sessions.configureProductionAccountPolicy(environment);
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class,()->sessions.issueForLogin(user.getId(),user.getPasswordHash()));
        verifyNoInteractions(repo);
    }


    @Test void productionDatabaseCollationAliasCannotIssueRefreshOrAuthenticate() {
        var old=issueDirect();
        var environment=new org.springframework.mock.env.MockEnvironment();
        environment.setActiveProfiles("production");
        sessions.configureProductionAccountPolicy(environment);
        assertFalse(UserService.ProductionRelease.blocksAuthentication(user)); // Java shortcut alone allows.
        when(users.countProductionEligibleAccountById(eq(user.getId()),any(),any())).thenReturn(0L);
        assertThrows(BadCredentialsException.class,()->sessions.issueForLogin(user.getId(),user.getPasswordHash()));
        when(users.findByUsernameForUpdate(user.getUsername())).thenReturn(Optional.of(user));
        assertThrows(BadCredentialsException.class,()->auth.refreshAccessToken(old.refresh()));
        when(repo.findActiveCandidate(old.row().getId())).thenReturn(Optional.of(old.row()));
        assertTrue(sessions.authenticateAccess(old.access()).isEmpty());
        verify(users,times(3)).countProductionEligibleAccountById(eq(user.getId()),any(),any());
    }

    @Test void productionDatabaseEligibilityOneAllowsOrdinaryAdministrator() {
        var environment=new org.springframework.mock.env.MockEnvironment();
        environment.setActiveProfiles("production");
        sessions.configureProductionAccountPolicy(environment);
        when(users.countProductionEligibleAccountById(eq(user.getId()),any(),any())).thenReturn(1L);
        var created=issueDirect();
        assertNotNull(created.access());
        when(repo.findActiveCandidate(created.row().getId())).thenReturn(Optional.of(created.row()));
        assertTrue(sessions.authenticateAccess(created.access()).isPresent());
        verify(users,times(2)).countProductionEligibleAccountById(eq(user.getId()),any(),any());
    }

    @Test void qaDoesNotQueryProductionDatabaseEligibility() {
        var created=issueDirect();
        when(repo.findActiveCandidate(created.row().getId())).thenReturn(Optional.of(created.row()));
        assertTrue(sessions.authenticateAccess(created.access()).isPresent());
        verify(users,never()).countProductionEligibleAccountById(any(),any(),any());
    }
}

