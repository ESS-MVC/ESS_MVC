package com.ess.modules.auth.service;

import java.util.Optional;
import java.util.OptionalLong;

import com.ess.config.JwtTokenProvider;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.AuthSessionRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.mvc.MvcAuthController;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(LoginIpAuthFlowTest.Config.class)
@WebAppConfiguration
class LoginIpAuthFlowTest {
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({MvcSecurityConfig.class, MvcAuthController.class, AuthService.class})
    static class Config {
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean PasswordEncoder encoder() { return mock(PasswordEncoder.class); }
        @Bean LoginAttemptService accounts() { return mock(LoginAttemptService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean LoginIpAttemptService ips() { return mock(LoginIpAttemptService.class); }
        @Bean AuthSessionRestoreGate restoreGate() { return new AuthSessionRestoreGate(); }
        @Bean UserService userService() { return mock(UserService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private LoginAttemptService accounts;
    @Autowired private AuthSessionService sessions;
    @Autowired private LoginIpAttemptService ips;
    @Autowired private WebApplicationContext context;
    private MockMvc mvc;
    private final byte[] testPeer = LoginPeerAddress.parse("127.0.0.25").orElseThrow();

    @BeforeEach
    void setup() {
        reset(users, encoder, accounts, sessions, ips);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void transportBlockIsCheckedBeforeAnyAccountOrPasswordLookups() throws Exception {
        when(ips.retryAfter(aryEq(testPeer))).thenReturn(OptionalLong.of(37));
        performLogin("known-fixture", "test-input")
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "37"))
                .andExpect(view().name("mvc/login"))
                .andExpect(model().attribute("error", "Qu\u00e1 nhi\u1ec1u l\u1ea7n \u0111\u0103ng nh\u1eadp. Vui l\u00f2ng th\u1eed l\u1ea1i sau."))
                .andExpect(model().attribute("retryAfterSeconds", 37L))
                .andExpect(model().attribute("form", hasProperty("password", nullValue())))
                .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                        result.getRequest().getSession(false)).isEmpty()));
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
        performLogin("missing-fixture", "wrong-input").andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"));
        verify(ips).recordFailure(aryEq(testPeer));
        verify(accounts).loginFailed("missing-fixture"); // The account store does not create a row for missing users.
        verifyNoInteractions(sessions);
    }

    @Test
    void successfulLoginChoosesTheFinalPeerGateWithoutClearingPeerFailures() throws Exception {
        when(users.findByUsernameOrEmail("known-fixture")).thenReturn(Optional.of(fixture()));
        when(encoder.matches("correct-input", "synthetic-hash")).thenReturn(true);
        when(sessions.issueForLogin(eq(81L), eq("synthetic-hash"), aryEq(testPeer)))
                .thenReturn(TokenDTO.builder().accessToken("opaque-fixture-response")
                        .refreshToken("synthetic-refresh-token").role("ROLE_ADMIN").build());
        performLogin("known-fixture", "correct-input")
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/mvc/dashboard"))
                .andExpect(result -> assertEquals(Optional.of("opaque-fixture-response"),
                        MvcSessionAuthenticationFilter.currentAccessToken(result.getRequest().getSession(false))));
        verify(sessions).issueForLogin(eq(81L), eq("synthetic-hash"), aryEq(testPeer));
        verify(ips, never()).recordFailure(any());
    }

    @Test
    void lockedAndUnknownPeerAttemptsConsumeBcryptWorkAndTheSameIpBudget() throws Exception {
        when(accounts.isPermanentlyLocked("permanent-fixture")).thenReturn(true);
        when(accounts.isBlocked("temporary-fixture")).thenReturn(true);
        when(users.findByUsernameOrEmail("missing-fixture")).thenReturn(Optional.empty());
        for (String identifier : java.util.List.of("permanent-fixture", "temporary-fixture", "missing-fixture")) {
            performLogin(identifier, "same-presented-input")
                    .andExpect(status().isUnauthorized()).andExpect(view().name("mvc/login"))
                    .andExpect(model().attribute("error", "Tên đăng nhập hoặc mật khẩu không chính xác."))
                    .andExpect(model().attributeDoesNotExist("retryAfterSeconds"))
                    .andExpect(header().doesNotExist("Retry-After"))
                    .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                            result.getRequest().getSession(false)).isEmpty()));
        }
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(encoder, times(3)).matches(eq("same-presented-input"), hash.capture());
        assertTrue(hash.getAllValues().stream().allMatch(hash.getValue()::equals));
        // Confirm that the dummy path is real BCrypt work with no account lookup or issuance.
        // The hash is only a dummy workload and is never an accepted verifier.
        assertFalse(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(10)
                .matches("same-presented-input", hash.getValue()));
        verify(ips, times(3)).recordFailure(aryEq(testPeer));
        verify(accounts, never()).loginFailed("permanent-fixture");
        verify(accounts, never()).loginFailed("temporary-fixture");
        verify(accounts).loginFailed("missing-fixture");
        verify(users, never()).findByUsernameOrEmail("permanent-fixture");
        verify(users, never()).findByUsernameOrEmail("temporary-fixture");
        verifyNoInteractions(sessions);
    }

    @Test
    void finalCredentialDenialAlsoConsumesPeerFailureWithoutIssuingSession() throws Exception {
        when(users.findByUsernameOrEmail("known-fixture")).thenReturn(Optional.of(fixture()));
        when(encoder.matches("correct-input", "synthetic-hash")).thenReturn(true);
        when(sessions.issueForLogin(eq(81L), eq("synthetic-hash"), aryEq(testPeer)))
                .thenThrow(new org.springframework.security.authentication.LockedException("account changed"));
        performLogin("known-fixture", "correct-input").andExpect(status().isUnauthorized())
                .andExpect(model().attributeDoesNotExist("retryAfterSeconds"))
                .andExpect(result -> assertTrue(MvcSessionAuthenticationFilter.currentAccessToken(
                        result.getRequest().getSession(false)).isEmpty()));
        verify(ips).recordFailure(aryEq(testPeer));
        verify(accounts, never()).loginFailedById(81L);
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

    private ResultActions performLogin(String account, String password) throws Exception {
        return mvc.perform(post("/mvc/login").with(csrf()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("username", account).param("password", password)
                .header("X-Forwarded-For", "192.0.2.15")
                .header("Forwarded", "for=192.0.2.16")
                .with(request -> { request.setRemoteAddr("127.0.0.25"); return request; }));
    }

    private static User fixture() {
        return User.builder().id(81L).username("known-fixture").email("alias@example.test")
                .passwordHash("synthetic-hash").role(new com.ess.modules.auth.entity.Role(1L, "ROLE_ADMIN")).build();
    }
}
