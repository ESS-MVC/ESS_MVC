package com.ess.config;

import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.room.controller.RoomController;
import com.ess.modules.room.service.RoomService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RoomController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenProvider.class})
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

    @Test
    void unauthenticatedRequestReturns401JsonEnvelope() throws Exception {
        mockMvc.perform(get("/rooms"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void refreshTokenCannotAuthenticateProtectedEndpoint() throws Exception {
        String refreshToken = jwtTokenProvider.generateRefreshToken("admin");

        mockMvc.perform(get("/rooms")
                        .header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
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
    @WithMockUser(roles = "STUDENT")
    void studentAccessingRoomEndpointReturns403JsonEnvelope() throws Exception {
        mockMvc.perform(get("/rooms"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void validAccessTokenCanAccessAuthorizedEndpoint() throws Exception {
        when(roomService.getAllRooms()).thenReturn(java.util.List.of());
        var now = java.time.Instant.now();
        String officerToken = jwtTokenProvider.generateSessionAccessToken("officer", "ROLE_EXAM_OFFICER",
                "CBKT", java.util.UUID.randomUUID().toString(), now, now.plusSeconds(60));
        when(authSessions.authenticateAccess(officerToken)).thenReturn(java.util.Optional.of(
                new AuthSessionService.ActivePrincipal("officer", "ROLE_EXAM_OFFICER")));

        mockMvc.perform(get("/rooms")
                        .header("Authorization", "Bearer " + officerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}
