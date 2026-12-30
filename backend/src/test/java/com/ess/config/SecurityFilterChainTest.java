package com.ess.config;

import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.catalog.RoomCatalogController;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.common.dto.PageResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.BadCredentialsException;
import com.ess.modules.room.service.RoomService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import com.ess.modules.admin.service.SystemAdminService;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({RoomCatalogController.class, MaintenanceModeFilter.HealthEndpoints.class})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenProvider.class, MvcSecurityConfig.class, MaintenanceModeFilter.class, RateLimitingFilter.class})
@AutoConfigureMockMvc
class SecurityFilterChainTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private RoomService roomService;

    @MockitoBean
    private AuthSessionService authSessions;

    @MockitoBean
    private AuthService auth;

    @MockitoBean
    private ApplicationAvailability availability;

    @MockitoBean
    private SystemAdminService systemAdminService;

    @MockitoBean
    private DataSource dataSource;

    private MockHttpSession serverSession(String access, String refresh) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken(access).refreshToken(refresh).build());
        return session;
    }

    @Test
    void unauthenticatedRequestReturns401JsonEnvelope() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.success").value(false));
        mockMvc.perform(get("/mvc/catalog/rooms"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(roomService);
    }

    @Test
    void refreshTokenCannotAuthenticateProtectedEndpoint() throws Exception {
        String refreshToken = jwtTokenProvider.generateRefreshToken("admin");

        mockMvc.perform(get("/actuator/env").header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.success").value(false));
        mockMvc.perform(get("/mvc/catalog/rooms").header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        when(authSessions.authenticateAccess(refreshToken)).thenReturn(java.util.Optional.empty());
        when(auth.refreshAccessToken("invalid")).thenThrow(new BadCredentialsException("invalid"));
        mockMvc.perform(get("/mvc/catalog/rooms").session(serverSession(refreshToken, "invalid")))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(roomService);
    }

    @Test
    void actuatorEndpointsOtherThanHealthRequireAdmin() throws Exception {
        var now = java.time.Instant.now();
        String officerToken = jwtTokenProvider.generateSessionAccessToken("officer", "ROLE_EXAM_OFFICER",
                "CBKT", java.util.UUID.randomUUID().toString(), now, now.plusSeconds(60));
        when(authSessions.authenticateAccess(officerToken)).thenReturn(java.util.Optional.of(
                new AuthSessionService.ActivePrincipal("officer", "ROLE_EXAM_OFFICER")));

        mockMvc.perform(get("/actuator/env")
                        .header("Authorization", "Bearer " + officerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void authenticatedAdminJwtCannotReachAnyRetiredRestRootOrChild() throws Exception {
        String token = authenticatedJwt("ADMIN");
        // Root + representative real historical subpath for every one of the 15 controllers.
        String[][] paths = {
                {"/faculties", "/faculties/1"},
                {"/rooms", "/rooms/1"},
                {"/subjects", "/subjects/resource-warnings"},
                {"/master-data", "/master-data/validation-report"},
                {"/lecturers", "/lecturers/1"},
                {"/invigilators", "/invigilators/my-duties"},
                {"/students", "/students/special-cases"},
                {"/student", "/student/exams"},
                {"/reports", "/reports/overview"},
                {"/notifications", "/notifications/publish-queue"},
                {"/account/password", "/account/password/retired"},
                {"/auth", "/auth/login"},
                {"/users", "/users/statistics"},
                {"/audit-logs", "/audit-logs/export"},
                {"/admin", "/admin/backups"}
        };
        for (String[] family : paths) {
            for (String path : family) {
                mockMvc.perform(get(path).header("Authorization", "Bearer " + token))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.success").value(false));
            }
        }
        verify(authSessions, times(paths.length * 2)).authenticateAccess(token);
        verifyNoInteractions(roomService, auth);
    }

    @Test
    void validJwtCannotMutateRetiredRoutesOrBypassNativeSessionSecurity() throws Exception {
        String token = authenticatedJwt("EXAM_OFFICER");
        for (String path : java.util.List.of("/rooms/import", "/subjects/import", "/master-data/confirm-clean",
                "/lecturers/import", "/students/import", "/notifications/publish-queue/retry-failed",
                "/auth/login", "/auth/refresh-token", "/auth/logout", "/admin/backup", "/account/password",
                "/exam-schedules", "/constraints", "/invigilator-duty/withdraw-requests",
                "/invigilators/withdraw-requests", "/invigilators/swap-candidates")) {
            mockMvc.perform(post(path).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.success").value(false));
        }
        mockMvc.perform(put("/subjects/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/rooms/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/auth/login")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/mvc/catalog/rooms").header("Authorization", "Bearer " + token))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        mockMvc.perform(post("/mvc/schedules/1/move-data").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        verify(authSessions, times(18)).authenticateAccess(token);
        verifyNoInteractions(roomService, auth);
    }

    @Test
    void healthProbesReportOnlyStatusAndReadinessRechecksMaintenanceAndDatabase() throws Exception {
        when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
        when(availability.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        Connection connection = mock(Connection.class);
        when(connection.isValid(1)).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(connection);
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        mockMvc.perform(head("/actuator/health/liveness"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
        verifyNoInteractions(dataSource);
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"UP\"}", true));
        verify(connection).close();
        when(systemAdminService.isMaintenanceMode()).thenReturn(true);
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"DOWN\"}", true));
        mockMvc.perform(head("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
        mockMvc.perform(head("/actuator/health"))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk());
        verify(dataSource, times(1)).getConnection();
        when(systemAdminService.isMaintenanceMode()).thenReturn(false);
        doThrow(new SQLException("synthetic private DB error")).when(dataSource).getConnection();
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"status\":\"DOWN\"}", true));
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        doReturn(connection).when(dataSource).getConnection();
        mockMvc.perform(head("/actuator/health/readiness"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
        when(availability.getLivenessState()).thenReturn(LivenessState.BROKEN);
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(head("/actuator/health/liveness"))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
        mockMvc.perform(post("/actuator/health/readiness")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/health/readiness/details")).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentReadinessTimeoutKeepsSingleHungWorkerUntilConnectionIsClosed() throws Exception {
        ApplicationAvailability states = mock(ApplicationAvailability.class);
        SystemAdminService maintenance = mock(SystemAdminService.class);
        DataSource pool = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(states.getLivenessState()).thenReturn(LivenessState.CORRECT);
        when(states.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        when(pool.getConnection()).thenAnswer(invocation -> {
            started.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new SQLException("synthetic test deadline");
            return connection;
        });
        when(connection.isValid(1)).thenReturn(true);
        doAnswer(invocation -> { closed.countDown(); return null; }).when(connection).close();

        var health = new MaintenanceModeFilter.HealthEndpoints(states, maintenance, pool);
        var clients = Executors.newFixedThreadPool(3);
        try {
            var first = clients.submit(health::readiness);
            assertTrue(started.await(3, TimeUnit.SECONDS));
            var second = clients.submit(health::readiness);
            assertEquals(503, first.get(3, TimeUnit.SECONDS).getStatusCode().value());
            assertEquals(503, second.get(3, TimeUnit.SECONDS).getStatusCode().value());
            // A new request after the first two timeouts must NOT re-submit the hung DB probe.
            assertEquals(503, clients.submit(health::readiness).get(3, TimeUnit.SECONDS).getStatusCode().value());
            verify(pool, times(1)).getConnection();
            assertEquals(200, health.liveness().getStatusCode().value());

            release.countDown();
            assertTrue(closed.await(3, TimeUnit.SECONDS));
            // The retained future must be allowed to finish in its own worker, then recover.
            assertEquals(200, clients.submit(health::readiness).get(3, TimeUnit.SECONDS).getStatusCode().value());
        } finally {
            release.countDown();
            health.stopChecker();
            clients.shutdownNow();
        }
    }

    @Test
    void maintenanceEnteringWhileProbeIsInFlightFailsClosedAfterLeaseCloses() throws Exception {
        ApplicationAvailability states = mock(ApplicationAvailability.class);
        SystemAdminService maintenance = mock(SystemAdminService.class);
        DataSource pool = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(states.getLivenessState()).thenReturn(LivenessState.CORRECT);
        when(states.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        when(pool.getConnection()).thenReturn(connection);
        when(connection.isValid(1)).thenAnswer(invocation -> {
            when(maintenance.isMaintenanceMode()).thenReturn(true);
            return true;
        });
        var health = new MaintenanceModeFilter.HealthEndpoints(states, maintenance, pool);
        try {
            assertEquals(503, health.readiness().getStatusCode().value());
            assertEquals(200, health.liveness().getStatusCode().value());
            verify(connection).close();
        } finally {
            health.stopChecker();
        }
    }

    private String authenticatedJwt(String role) {
        var now = java.time.Instant.now();
        String token = jwtTokenProvider.generateSessionAccessToken("fixture-"+role, "ROLE_"+role,
                "fixture", java.util.UUID.randomUUID().toString(), now, now.plusSeconds(60));
        when(authSessions.authenticateAccess(token)).thenReturn(java.util.Optional.of(
                new AuthSessionService.ActivePrincipal("fixture-"+role, "ROLE_"+role)));
        return token;
    }

    @Test
    void studentAccessingRoomEndpointReturns403() throws Exception {
        when(authSessions.authenticateAccess("student-access")).thenReturn(java.util.Optional.of(
                new AuthSessionService.ActivePrincipal("student", "ROLE_STUDENT")));
        mockMvc.perform(get("/mvc/catalog/rooms").session(serverSession("student-access", "refresh")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(roomService);
    }

    @Test
    void validAccessTokenCanAccessAuthorizedEndpoint() throws Exception {
        when(roomService.searchRooms(isNull(), isNull(), eq(0), anyInt())).thenReturn(
                new PageResponse<>(java.util.List.of(), 0, 20, 0, 0));
        var now = java.time.Instant.now();
        String officerToken = jwtTokenProvider.generateSessionAccessToken("officer", "ROLE_EXAM_OFFICER",
                "CBKT", java.util.UUID.randomUUID().toString(), now, now.plusSeconds(60));
        when(authSessions.authenticateAccess(officerToken)).thenReturn(java.util.Optional.of(
                new AuthSessionService.ActivePrincipal("officer", "ROLE_EXAM_OFFICER")));

        mockMvc.perform(get("/mvc/catalog/rooms").session(serverSession(officerToken, "refresh")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/catalog/rooms"))
                .andExpect(model().attributeExists("rows"));
        verify(roomService).searchRooms(isNull(), isNull(), eq(0), anyInt());
    }
}
