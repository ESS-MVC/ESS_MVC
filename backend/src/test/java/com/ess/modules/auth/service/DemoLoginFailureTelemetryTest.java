package com.ess.modules.auth.service;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.mvc.MvcAuthController;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(OutputCaptureExtension.class)
class DemoLoginFailureTelemetryTest {
    private static final String EVENT = "event=demo_auth_failed";
    private static final String CANONICAL = "qa-demo-staff";
    private static final String ALIAS = "qa-demo@example.test";
    private static final String WRONG = "demo-invalid-fixture-value";

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final LoginAttemptService attempts = mock(LoginAttemptService.class);
    private final AuthSessionService sessions = mock(AuthSessionService.class);
    private final User account = User.builder().id(901L).username(CANONICAL).email(ALIAS)
            .passwordHash("mock-verifier-value").build();

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner()
                .withBean(UserRepository.class, () -> users)
                .withBean(PasswordEncoder.class, () -> encoder)
                .withBean(LoginAttemptService.class, () -> attempts)
                .withBean(AuthSessionService.class, () -> sessions)
                .withBean(LoginIpAttemptService.class, () -> mock(LoginIpAttemptService.class))
                .withBean(AuthSessionRestoreGate.class, AuthSessionRestoreGate::new)
                .withUserConfiguration(AuthService.class);
    }

    @Test
    void defaultModeDoesNotEmitTelemetryAndExistingUnauthorizedResponseIsPreserved(CapturedOutput output) {
        when(users.findByUsernameOrEmail(ALIAS)).thenReturn(Optional.of(account));
        context().run(context -> {
            assertThat(context.containsBean("demoLoginFailureTelemetry")).isFalse();
            failure(mvc(context.getBean(AuthService.class)), ALIAS, "127.0.0.1");
            assertThat(output.getAll()).doesNotContain(EVENT);
        });
        verify(attempts).loginFailedById(account.getId());
        verifyNoInteractions(sessions);
    }

    private static MockMvc mvc(AuthService service) {
        return MockMvcBuilders.standaloneSetup(
                new MvcAuthController(service, mock(UserService.class), new HttpSessionCsrfTokenRepository())).build();
    }

    private static void failure(MockMvc mvc, String accountName, String peer) throws Exception {
        mvc.perform(post("/mvc/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", accountName).param("password", WRONG)
                        .with(request -> { request.setRemoteAddr(peer); return request; }))
                .andExpect(status().isUnauthorized())
                .andExpect(view().name("mvc/login"))
                .andExpect(model().attribute("error",
                        "T\u00ean \u0111\u0103ng nh\u1eadp ho\u1eb7c m\u1eadt kh\u1ea9u kh\u00f4ng ch\u00ednh x\u00e1c."))
                .andExpect(model().attribute("form", hasProperty("password", nullValue())))
                .andExpect(result -> assertThat(MvcSessionAuthenticationFilter.currentAccessToken(
                        result.getRequest().getSession(false))).isEmpty());
    }
}
