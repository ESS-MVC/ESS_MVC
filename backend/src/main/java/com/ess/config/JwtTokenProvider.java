package com.ess.config;

import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
public class JwtTokenProvider {

    private static final String TOKEN_TYPE_CLAIM = "tokenType";
    private static final String SESSION_ID_CLAIM = "sid";

    public record SessionClaims(String username, String role, String tokenType, String sessionId) {}

    @Value("${app.jwt.secret:404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970}")
    private String jwtSecret;

    @Value("${app.jwt.expiration-ms:3600000}")
    private long jwtExpirationMs;

    @Value("${app.jwt.refresh-expiration-ms:604800000}")
    private long jwtRefreshExpirationMs;

    private SecretKey getSigningKey() {
        byte[] keyBytes = Decoders.BASE64.decode(jwtSecret);
        return Keys.hmacShaKeyFor(keyBytes);
    }

    public String generateAccessToken(String username, String role, String fullName) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtExpirationMs);

        return Jwts.builder()
                .subject(username)
                .claim("role", role)
                .claim("fullName", fullName)
                .claim(TOKEN_TYPE_CLAIM, "access")
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(getSigningKey())
                .compact();
    }

    public String generateRefreshToken(String username) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtRefreshExpirationMs);

        return Jwts.builder()
                .subject(username)
                .claim(TOKEN_TYPE_CLAIM, "refresh")
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(getSigningKey())
                .compact();
    }

    public String generateSessionAccessToken(String username, String role, String fullName, String sid,
            Instant issuedAt, Instant expiresAt) {
        return Jwts.builder()
                .subject(username).id(UUID.randomUUID().toString()).claim("role", role).claim("fullName", fullName)
                .claim(TOKEN_TYPE_CLAIM, "access").claim(SESSION_ID_CLAIM, sid)
                .issuedAt(Date.from(issuedAt)).expiration(Date.from(expiresAt))
                .signWith(getSigningKey()).compact();
    }

    public String generateSessionRefreshToken(String username, String sid, Instant issuedAt, Instant expiresAt) {
        return Jwts.builder()
                .subject(username).id(UUID.randomUUID().toString())
                .claim(TOKEN_TYPE_CLAIM, "refresh").claim(SESSION_ID_CLAIM, sid)
                .issuedAt(Date.from(issuedAt)).expiration(Date.from(expiresAt))
                .signWith(getSigningKey()).compact();
    }

    public Optional<SessionClaims> readSessionClaims(String token) {
        if (!StringUtils.hasText(token)) {
            return Optional.empty();
        }
        try {
            Claims claims = parseClaims(token);
            String sid = claims.get(SESSION_ID_CLAIM, String.class);
            String kind = claims.get(TOKEN_TYPE_CLAIM, String.class);
            if (sid == null || !UUID.fromString(sid).toString().equals(sid)
                    || !StringUtils.hasText(claims.getSubject())
                    || claims.getIssuedAt() == null || claims.getExpiration() == null
                    || (!"access".equals(kind) && !"refresh".equals(kind))
                    || ("refresh".equals(kind) && !StringUtils.hasText(claims.getId()))) {
                return Optional.empty();
            }
            return Optional.of(new SessionClaims(claims.getSubject(), claims.get("role", String.class), kind, sid));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public String getUsernameFromToken(String token) {
        return parseClaims(token).getSubject();
    }

    public String getRoleFromToken(String token) {
        return parseClaims(token).get("role", String.class);
    }

    public String getTokenType(String token) {
        return parseClaims(token).get(TOKEN_TYPE_CLAIM, String.class);
    }

    public Date getExpirationDateFromToken(String token) {
        return parseClaims(token).getExpiration();
    }

    public long getRemainingExpirationMs(String token) {
        try {
            Date expiration = getExpirationDateFromToken(token);
            if (expiration == null) {
                return jwtExpirationMs;
            }
            long remaining = expiration.getTime() - System.currentTimeMillis();
            return Math.max(0, remaining);
        } catch (Exception e) {
            return jwtExpirationMs;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean validateToken(String authToken) {
        if (!StringUtils.hasText(authToken)) {
            return false;
        }
        try {
            parseClaims(authToken);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("JWT Token không hợp lệ: {}", e.getMessage());
            return false;
        }
    }

    public long getExpirationMs() {
        return jwtExpirationMs;
    }

    public long getRefreshExpirationMs() {
        return jwtRefreshExpirationMs;
    }
}

