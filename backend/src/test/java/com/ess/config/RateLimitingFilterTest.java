package com.ess.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ESS-244: Unit Tests cho RateLimitingFilter giới hạn 60 requests/phút/IP (HTTP 429) cho API tra cứu (NFR-P03).
 */
class RateLimitingFilterTest {

    private RateLimitingFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RateLimitingFilter();
    }

    @Test
    @DisplayName("ESS-244: Gửi 70 requests/phút từ 1 IP -> 60 requests đầu qua, từ request 61 trả HTTP 429 kèm Retry-After")
    void blocksFrom61stRequestWithHttp429() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        int passed = 0;
        int blocked = 0;

        for (int i = 1; i <= 70; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/student-exams/my-schedule");
            req.setRemoteAddr("192.168.1.50");
            MockHttpServletResponse res = new MockHttpServletResponse();

            filter.doFilter(req, res, chain);
            if (res.getStatus() == 429) {
                blocked++;
                assertNotNull(res.getHeader("Retry-After"));
                assertTrue(res.getContentAsString().contains("\"success\":false"));
            } else {
                passed++;
            }
        }

        assertEquals(60, passed);
        assertEquals(10, blocked);
        verify(chain, times(60)).doFilter(any(), any());
    }

    @Test
    @DisplayName("ESS-244: Hai IP khác nhau có hạn mức 60 req/phút độc lập")
    void separateIpsHaveIndependentBuckets() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        for (int i = 0; i < 60; i++) {
            MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/api/v1/invigilator-duty/teacher/1");
            req1.setRemoteAddr("10.0.0.1");
            filter.doFilter(req1, new MockHttpServletResponse(), chain);
        }

        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/api/v1/invigilator-duty/teacher/1");
        req2.setRemoteAddr("10.0.0.2");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        filter.doFilter(req2, res2, chain);

        assertEquals(200, res2.getStatus());
        verify(chain, times(61)).doFilter(any(), any());
    }

    @Test
    @DisplayName("ESS-244: Các API ngoài phạm vi tra cứu (/auth/login, /rooms) không bị chặn rate limit")
    void nonLookupEndpointsAreNotRateLimited() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        for (int i = 0; i < 75; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/rooms");
            req.setRemoteAddr("10.0.0.9");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            assertEquals(200, res.getStatus());
        }
        verify(chain, times(75)).doFilter(any(), any());
    }

    @Test
    @DisplayName("ESS-244 / DEFECT-06: API /api/v1/student/exams cũng áp dụng giới hạn 60 req/phút (70 req -> 10 req trả 429)")
    void studentPortalExamsEndpointIsRateLimitedAt60PerMinute() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        int ok = 0;
        int blocked = 0;
        for (int i = 0; i < 70; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/student/exams");
            req.setRemoteAddr("10.0.0.55");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            if (res.getStatus() == 429) {
                blocked++;
                assertNotNull(res.getHeader("Retry-After"));
            } else {
                ok++;
            }
        }
        assertEquals(60, ok);
        assertEquals(10, blocked);
    }

    @Test
    @DisplayName("ESS-244: Untrusted client cannot spoof X-Forwarded-For to bypass 60 req/min limit")
    void untrustedRemoteAddrCannotBypassViaSpoofedXForwardedFor() throws Exception {
        FilterChain chain = mock(FilterChain.class);
        int ok = 0;
        int blocked = 0;
        for (int i = 1; i <= 65; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/student/exams");
            req.setRemoteAddr("203.0.113.10");
            req.addHeader("X-Forwarded-For", "198.51.100." + i);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, chain);
            if (res.getStatus() == 429) {
                blocked++;
            } else {
                ok++;
            }
        }
        assertEquals(60, ok);
        assertEquals(5, blocked);
    }

    @Test
    @DisplayName("Phase 5: Áp dụng rate limit cho các route portal thực tế (/invigilators/my-duties, /my-summary, /withdraw-requests, /student/profile)")
    void activePortalRoutesAreRateLimited() {
        assertTrue(filter.isRateLimitedPath("/api/v1/invigilators/my-duties"));
        assertTrue(filter.isRateLimitedPath("/api/v1/invigilators/my-summary"));
        assertTrue(filter.isRateLimitedPath("/api/v1/invigilators/withdraw-requests/me"));
        assertTrue(filter.isRateLimitedPath("/api/v1/student/profile"));
        assertTrue(filter.isRateLimitedPath("/api/v1/mvc/student/profile"));
        assertTrue(filter.isRateLimitedPath("/api/v1/mvc/teacher"));
        assertTrue(filter.isRateLimitedPath("/api/v1/mvc/teacher/export.pdf"));
        assertTrue(filter.isRateLimitedPath("/api/v1/mvc/teacher/withdrawals"));
    }

    @Test
    void jiraLookupFamiliesShareOneBoundedWindowAndExpireAtExactBoundary() throws Exception {
        AtomicLong clock = new AtomicLong(5_000L);
        RateLimitingFilter timed = new RateLimitingFilter(clock::get);
        FilterChain chain = mock(FilterChain.class);
        for (int i = 0; i < 60; i++) {
            String path = i % 2 == 0 ? "/api/v1/student-exams/my-schedule" : "/api/v1/invigilator-duty/my-duties";
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setRemoteAddr("192.0.2.45");
            MockHttpServletResponse response = new MockHttpServletResponse();
            timed.doFilter(request, response, chain);
            assertEquals(200, response.getStatus());
        }
        clock.addAndGet(59_999L);
        MockHttpServletRequest blocked = new MockHttpServletRequest("GET", "/api/v1/student/exams");
        blocked.setRemoteAddr("192.0.2.45");
        MockHttpServletResponse denied = new MockHttpServletResponse();
        timed.doFilter(blocked, denied, chain);
        assertEquals(429, denied.getStatus());
        assertEquals("1", denied.getHeader("Retry-After"));
        clock.incrementAndGet();
        MockHttpServletRequest next = new MockHttpServletRequest("GET", "/api/v1/student-exams");
        next.setRemoteAddr("192.0.2.45");
        MockHttpServletResponse admitted = new MockHttpServletResponse();
        timed.doFilter(next, admitted, chain);
        assertEquals(200, admitted.getStatus());
        verify(chain, times(61)).doFilter(any(), any());
    }

    @Test
    void matchesExactLookupRouteSegmentsWithoutAffectingUnrelatedResources() {
        assertTrue(filter.isRateLimitedPath("/api/v1/student-exams"));
        assertTrue(filter.isRateLimitedPath("/api/v1/invigilator-duty/my-duties"));
        assertTrue(filter.isRateLimitedPath("/student/exams/lookup/DEMO001"));
        assertFalse(filter.isRateLimitedPath("/api/v1/student-exams-archive"));
        assertFalse(filter.isRateLimitedPath("/api/v1/reports/student-exams"));
        assertFalse(filter.isRateLimitedPath("/api/v1/invigilator-duty-admin"));
    }
}

