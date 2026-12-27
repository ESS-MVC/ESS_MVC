package com.ess.modules.auth.service;

import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.modules.auth.controller.AuthController;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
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
        return MockMvcBuilders.standaloneSetup(new AuthController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static void failure(MockMvc mvc, String accountName, String peer) throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(body(accountName, WRONG))
                        .with(request -> { request.setRemoteAddr(peer); return request; }))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Thông tin đăng nhập không chính xác"));
    }

    private static String body(String name, String password) {
        return "{\"username\":\"" + name + "\",\"password\":\"" + password + "\"}";
    }
}
