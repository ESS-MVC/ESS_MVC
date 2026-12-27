package com.ess.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class PasswordEncoderFunctionalTest {

    @Test
    void applicationEncoderUsesDifferentSaltsAndAuthenticatesOnlyTheMatchingInput() {
        var encoder = new SecurityConfig(mock(JwtAuthenticationFilter.class)).passwordEncoder();
        assertInstanceOf(BCryptPasswordEncoder.class, encoder);

        String sample = "feature-fixture-password";
        String first = encoder.encode(sample);
        String second = encoder.encode(sample);

        assertNotEquals(first, second, "Independent encodings must not reuse a salt");
        assertTrue(encoder.matches(sample, first));
        assertTrue(encoder.matches(sample, second));
        assertFalse(encoder.matches("different-fixture-password", first));
        assertFalse(encoder.matches("different-fixture-password", second));
    }
}
