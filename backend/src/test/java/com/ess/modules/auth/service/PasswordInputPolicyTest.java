package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordInputPolicyTest {
    @Test
    void checksBytesNotCharactersAndPreservesExactBcryptBoundary() {
        assertTrue(PasswordInputPolicy.isWithinBcryptLimit("x".repeat(72)));
        assertTrue(PasswordInputPolicy.isWithinBcryptLimit("€".repeat(24)));
        assertFalse(PasswordInputPolicy.isWithinBcryptLimit("x".repeat(73)));
        assertFalse(PasswordInputPolicy.isWithinBcryptLimit("€".repeat(25)));
        assertEquals(400, assertThrows(BusinessException.class,
                () -> PasswordInputPolicy.requireWithinBcryptLimit("€".repeat(25))).getCode());
    }
}
