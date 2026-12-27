package com.ess.modules.auth.service;

import java.util.Optional;
import java.util.OptionalLong;

import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.config.JwtTokenProvider;
import com.ess.modules.auth.controller.AuthController;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LoginIpAuthFlowTest {
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final LoginAttemptService accounts = mock(LoginAttemptService.class);
    private final AuthSessionService sessions = mock(AuthSessionService.class);
    private final LoginIpAttemptService ips = mock(LoginIpAttemptService.class);
    private final AuthService auth = new AuthService(users, encoder, accounts, sessions,
            new AuthSessionRestoreGate(), ips);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AuthController(auth))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final byte[] testPeer = LoginPeerAddress.parse("127.0.0.25").orElseThrow();

    @Test
    void transportBlockIsCheckedBeforeAnyAccountOrPasswordLookups() throws Exception {
        when(ips.retryAfter(aryEq(testPeer))).thenReturn(OptionalLong.of(37));
        performLogin("known-fixture", "test-input")
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "37"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Có quá nhiều lần đăng nhập không thành công. Vui lòng thử lại sau."));
        verifyNoInteractions(accounts, users, encoder, sessions);
        verify(ips, never()).recordFailure(any());
    }

    @Test
    void thresholdResponseUsesTransportPeerAndRetainsTheSeparateAccountFailure() throws Exception {
        when(users.findByUsernameOrEmail("alias@example.test")).thenReturn(Optional.of(fixture()));
        when(ips.recordFailure(aryEq(testPeer))).thenReturn(OptionalLong.of(300));
        performLogin("alias@example.test", "wrong-input")
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "300"));
        var order = inOrder(accounts, ips);
        order.verify(ips).retryAfter(aryEq(testPeer));
        order.verify(accounts).loginFailedById(81L);
        verify(accounts, never()).loginFailed("known-fixture");
        order.verify(ips).recordFailure(aryEq(testPeer));
        verifyNoInteractions(sessions);
    }

    @Test
    void unknownAccountAddsOnlyIpStateAndRetainsUnauthorizedBeforeThreshold() throws Exception {
        when(users.findByUsernameOrEmail("missing-fixture")).thenReturn(Optional.empty());
        performLogin("missing-fixture", "wrong-input").andExpect(status().isUnauthorized());
        verify(ips).recordFailure(aryEq(testPeer));
        verify(accounts).loginFailed("missing-fixture"); // The account store does not create a row for missing users.
        verifyNoInteractions(sessions);
    }

    @Test
    void successfulLoginChoosesTheFinalPeerGateWithoutClearingPeerFailures() throws Exception {
        when(users.findByUsernameOrEmail("known-fixture")).thenReturn(Optional.of(fixture()));
        when(encoder.matches("correct-input", "synthetic-hash")).thenReturn(true);
        when(sessions.issueForLogin(eq(81L), eq("synthetic-hash"), aryEq(testPeer)))
                .thenReturn(TokenDTO.builder().accessToken("opaque-fixture-response").build());
        performLogin("known-fixture", "correct-input")
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        verify(sessions).issueForLogin(eq(81L), eq("synthetic-hash"), aryEq(testPeer));
        verify(ips, never()).recordFailure(any());
    }

    @Test
    void finalGateFailurePrecedesUserLockAndSessionIssuance() {
        var store = mock(AuthSessionRepository.class);
        var provider = mock(JwtTokenProvider.class);
        var issuer = new AuthSessionService(users, store, provider, new AuthSessionRestoreGate(), ips);
        doThrow(new LoginIpThrottledException(48)).when(ips).requireAllowedForIssuance(aryEq(testPeer));
        var limit = assertThrows(LoginIpThrottledException.class,
                () -> issuer.issueForLogin(81L, "synthetic-hash", testPeer));
        assertEquals(48, limit.getRetryAfterSeconds());
        verifyNoInteractions(users, store, provider);
    }

    private org.springframework.test.web.servlet.ResultActions performLogin(String account, String password)
            throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + account + "\",\"password\":\"" + password + "\"}")
                .header("X-Forwarded-For", "192.0.2.15")
                .header("Forwarded", "for=192.0.2.16")
                .with(request -> { request.setRemoteAddr("127.0.0.25"); return request; }));
    }

    private static User fixture() {
        return User.builder().id(81L).username("known-fixture").email("alias@example.test")
                .passwordHash("synthetic-hash").build();
    }
}
