package com.ess.modules.auth.service;

import com.ess.config.JwtTokenProvider;
import com.ess.config.JwtTokenProvider.SessionClaims;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.AuthSession;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthSessionService {
    private static final String BAD_REFRESH = "Refresh Token không hợp lệ hoặc đã hết hạn";

    private final UserRepository users;
    private final AuthSessionRepository sessions;
    private final JwtTokenProvider tokens;
    private final AuthSessionRestoreGate restoreGate;
    private final LoginIpAttemptService ipAttempts;

    // Field injection avoids invoking a method on registered mock instances in non-production slices.
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.core.env.Environment productionEnvironment;

    void configureProductionAccountPolicy(org.springframework.core.env.Environment environment) {
        productionEnvironment=environment;
    }

    private boolean eligibleProductionAccount(User user) {
        return productionEnvironment==null || !productionEnvironment.acceptsProfiles(org.springframework.core.env.Profiles.of("production"))
                || UserService.ProductionRelease.eligibleAccount(users,user);
    }

    private void requireProductionAccount(User user) {
        if (!eligibleProductionAccount(user)) throw new BadCredentialsException("Account is not eligible.");
    }

    /** Preserve only the four documented roles and their existing exact unprefixed equivalents. */
    public static String canonicalRole(String role) {
        if (role == null) return null;
        return switch (role) {
            case "ADMIN", "ROLE_ADMIN" -> "ROLE_ADMIN";
            case "EXAM_OFFICER", "ROLE_EXAM_OFFICER" -> "ROLE_EXAM_OFFICER";
            case "TEACHER", "ROLE_TEACHER" -> "ROLE_TEACHER";
            case "STUDENT", "ROLE_STUDENT" -> "ROLE_STUDENT";
            default -> null;
        };
    }

    public static boolean isSupportedRole(String role) {
        return canonicalRole(role) != null;
    }

    private static boolean hasSupportedRole(User user) {
        return user.getRole() != null && isSupportedRole(user.getRole().getRoleName());
    }

    public record ActivePrincipal(String username, String role) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenDTO issueForLogin(Long userId, String verifiedPasswordHash) {
        return issueLockedUserSession(userId, verifiedPasswordHash);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenDTO issueForLogin(Long userId, String verifiedPasswordHash, byte[] peerAddress) {
        ipAttempts.requireAllowedForIssuance(peerAddress);
        return issueLockedUserSession(userId, verifiedPasswordHash);
    }

    private TokenDTO issueLockedUserSession(Long userId, String verifiedPasswordHash) {
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new BadCredentialsException("Thông tin đăng nhập không chính xác"));
        requireProductionAccount(user);
        ensureNotLocked(user);
        // A reset that committed after password verification must not be followed by a new session.
        if (!Objects.equals(verifiedPasswordHash, user.getPasswordHash())) {
            throw new BadCredentialsException("Thông tin đăng nhập không chính xác");
        }
        String sid = UUID.randomUUID().toString();
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plusMillis(tokens.getRefreshExpirationMs()).truncatedTo(ChronoUnit.SECONDS);
        TokenDTO issued = mint(user, sid, now, expiresAt);
        // The attempt reset and durable session must commit together under the same user lock.
        user.setFailedAttempts(0);
        sessions.save(AuthSession.builder().id(sid).user(user)
                .refreshTokenSha256(digest(issued.getRefreshToken())).expiresAt(toUtc(expiresAt)).build());
        return issued;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TokenDTO refresh(String rawToken) {
        String refresh = StringUtils.hasText(rawToken) ? rawToken.trim() : "";
        SessionClaims claims = exactClaims(refresh, "refresh")
                .orElseThrow(() -> new BadCredentialsException(BAD_REFRESH));
        User user = users.findByUsernameForUpdate(claims.username())
                .filter(u -> claims.username().equals(u.getUsername()))
                .orElseThrow(() -> new BadCredentialsException(BAD_REFRESH));
        requireProductionAccount(user);
        ensureNotLocked(user);
        AuthSession session = sessions.findForUpdate(claims.sessionId(), user.getId())
                .orElseThrow(() -> new BadCredentialsException(BAD_REFRESH));
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = session.getExpiresAt().toInstant(ZoneOffset.UTC);
        if (!now.isBefore(expiresAt) || !matchesDigest(session, refresh)) {
            throw new BadCredentialsException(BAD_REFRESH);
        }
        TokenDTO rotated = mint(user, session.getId(), now, expiresAt);
        session.setRefreshTokenSha256(digest(rotated.getRefreshToken()));
        return rotated;
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Optional<ActivePrincipal> authenticateAccess(String rawToken) {
        return exactClaims(rawToken, "access").flatMap(claims ->
                sessions.findActiveCandidate(claims.sessionId())
                        .filter(s -> Instant.now().isBefore(s.getExpiresAt().toInstant(ZoneOffset.UTC)))
                        .map(AuthSession::getUser)
                        .filter(u -> eligibleProductionAccount(u) && !u.isLocked() && claims.username().equals(u.getUsername())
                                && hasSupportedRole(u) && StringUtils.hasText(claims.role())
                                && claims.role().equals(u.getRole().getRoleName()))
                        .map(u -> new ActivePrincipal(u.getUsername(), u.getRole().getRoleName())));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void logout(String authHeader, String rawRefresh) {
        String header = StringUtils.hasText(authHeader) ? authHeader.trim() : "";
        String access = header.startsWith("Bearer ") ? header.substring(7).trim() : header;
        String refresh = StringUtils.hasText(rawRefresh) ? rawRefresh.trim() : "";
        Optional<SessionClaims> accessClaims = exactClaims(access, "access");
        // A valid access header takes precedence; a mismatched optional body cannot revoke another session.
        Optional<SessionClaims> target = accessClaims.or(() -> exactClaims(refresh, "refresh"));
        target.ifPresent(claims ->
                users.findByUsernameForUpdate(claims.username())
                        .filter(u -> claims.username().equals(u.getUsername()))
                        .flatMap(u -> sessions.findForUpdate(claims.sessionId(), u.getId()))
                        .filter(s -> accessClaims.isPresent() || matchesDigest(s, refresh))
                        .ifPresent(sessions::delete));
    }

    /** Caller has already locked the user and must commit the account mutation together with revocation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeForUser(Long userId) {
        sessions.revokeForUser(userId);
    }

    public AuthSessionRestoreGate.RestorePermit pauseIssuanceForRestore() {
        return restoreGate.pauseForRestore();
    }

    /** Native restore runs outside this transaction; the caller must hold the local issuance barrier. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllSessionsAfterRestore() {
        sessions.revokeAll();
    }

    @Scheduled(fixedDelayString = "PT1H")
    @Transactional
    public void purgeExpiredSessions() {
        sessions.removeExpired(toUtc(Instant.now()));
    }

    private TokenDTO mint(User user, String sid, Instant now, Instant expiresAt) {
        // The locked authoritative user must have one supported application role. This check is
        // shared by initial issuance and refresh, before any session write or attempt reset.
        if (!hasSupportedRole(user) || !now.isBefore(expiresAt)) {
            throw new BadCredentialsException(BAD_REFRESH);
        }
        Instant accessExpires = now.plusMillis(tokens.getExpirationMs()).truncatedTo(ChronoUnit.SECONDS);
        if (accessExpires.isAfter(expiresAt)) {
            accessExpires = expiresAt;
        }
        String role = user.getRole().getRoleName();
        return TokenDTO.builder()
                .accessToken(tokens.generateSessionAccessToken(user.getUsername(), role, user.getFullName(),
                        sid, now, accessExpires))
                .refreshToken(tokens.generateSessionRefreshToken(user.getUsername(), sid, now, expiresAt))
                .tokenType("Bearer")
                .expiresIn((accessExpires.toEpochMilli() - now.toEpochMilli()) / 1000)
                .role(role).username(user.getUsername()).fullName(user.getFullName()).build();
    }

    private Optional<SessionClaims> exactClaims(String token, String type) {
        return tokens.readSessionClaims(token).filter(c -> type.equals(c.tokenType()));
    }

    private static void ensureNotLocked(User user) {
        if (user.isLocked()) {
            throw new LockedException("Tài khoản hiện đang bị khóa");
        }
    }

    private static LocalDateTime toUtc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static boolean matchesDigest(AuthSession session, String token) {
        return MessageDigest.isEqual(session.getRefreshTokenSha256().getBytes(StandardCharsets.US_ASCII),
                digest(token).getBytes(StandardCharsets.US_ASCII));
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Required secure digest unavailable", ex);
        }
    }
}

