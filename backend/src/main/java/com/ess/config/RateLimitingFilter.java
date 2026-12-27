package com.ess.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * ESS-244: Bộ lọc giới hạn tần suất truy vấn (Rate Limiting) 60 requests/phút/IP (HTTP 429)
 * áp dụng cho các API tra cứu lịch thi (NFR-P03).
 */
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    public static final int MAX_REQUESTS_PER_MINUTE = 60;
    public static final long WINDOW_MILLIS = 60_000L;
    private static final int CLEANUP_THRESHOLD = 512;
    private static final String API_PREFIX = "/api/v1";
    private static final Set<String> LOOKUP_PREFIXES = Set.of(
            "/student-exams", "/student/exams", "/student/profile", "/student-portal",
            "/invigilator-duty", "/invigilators/my-duties", "/invigilators/my-summary",
            "/invigilators/withdraw-requests", "/teacher-portal", "/mvc/student", "/mvc/teacher", "/mvc/withdrawals"
    );

    private final ConcurrentHashMap<String, Deque<Long>> requestWindows = new ConcurrentHashMap<>();
    private final LongSupplier nowMillis;

    public RateLimitingFilter() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    RateLimitingFilter(LongSupplier nowMillis) {
        this.nowMillis = nowMillis;
    }
    private Set<String> trustedProxies = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    @Value("${app.audit.trusted-proxies:127.0.0.1,::1,0:0:0:0:0:0:0:1}")
    public void setTrustedProxies(String configuredProxies) {
        if (configuredProxies == null || configuredProxies.isBlank()) {
            this.trustedProxies = Set.of();
            return;
        }
        this.trustedProxies = Arrays.stream(configuredProxies.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (!isRateLimitedPath(uri)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = resolveClientIp(request);
        long now = nowMillis.getAsLong();
        if (requestWindows.size() > CLEANUP_THRESHOLD) {
            pruneExpiredWindows(now);
        }
        AtomicLong retryAfterSeconds = new AtomicLong();
        // Keep eviction and admission coordinated by the same IP map entry.
        requestWindows.compute(clientIp, (key, existing) -> {
            long admissionTime = nowMillis.getAsLong();
            Deque<Long> timestamps = existing == null ? new ArrayDeque<>() : existing;
            while (!timestamps.isEmpty() && admissionTime - timestamps.peekFirst() >= WINDOW_MILLIS) {
                timestamps.pollFirst();
            }

            if (timestamps.size() >= MAX_REQUESTS_PER_MINUTE) {
                long remaining = WINDOW_MILLIS - (admissionTime - timestamps.getFirst());
                retryAfterSeconds.set(Math.max(1L, (remaining + 999L) / 1000L));
            } else {
                timestamps.addLast(admissionTime);
            }
            return timestamps;
        });
        long retry = retryAfterSeconds.get();
        if (retry > 0) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retry));
            response.setContentType("application/json;charset=UTF-8");
            String timestamp = LocalDateTime.now().toString();
            response.getWriter().write(
                    "{\"success\":false,\"message\":\"Bạn đã vượt quá giới hạn 60 yêu cầu/phút. Vui lòng thử lại sau "
                            + retry + " giây.\",\"data\":null,\"timestamp\":\"" + timestamp + "\"}"
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    public boolean isRateLimitedPath(String uri) {
        if (uri == null) return false;
        String path = uri.startsWith(API_PREFIX + "/") ? uri.substring(API_PREFIX.length()) : uri;
        return LOOKUP_PREFIXES.stream()
                .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    public void resetCounters() {
        requestWindows.clear();
    }

    private void pruneExpiredWindows(long now) {
        for (String key : requestWindows.keySet()) {
            requestWindows.computeIfPresent(key, (ip, timestamps) -> {
                Long newest = timestamps.peekLast();
                return newest == null || now - newest >= WINDOW_MILLIS ? null : timestamps;
            });
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr() != null ? request.getRemoteAddr().trim() : "unknown";
        if (trustedProxies.contains(remoteAddr)) {
            String xff = request.getHeader("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String candidate = xff.split(",")[0].trim();
                if (!candidate.isEmpty()) {
                    return candidate;
                }
            }
        }
        return remoteAddr;
    }
}

