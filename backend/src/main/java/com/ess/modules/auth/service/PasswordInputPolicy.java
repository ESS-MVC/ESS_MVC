package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;

/** BCrypt accepts at most 72 UTF-8 bytes; verification must not accept a truncated input. */
public final class PasswordInputPolicy {
    private PasswordInputPolicy() {}

    public static boolean isWithinBcryptLimit(String value) {
        return value != null && value.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    public static void requireWithinBcryptLimit(String value) {
        if (!isWithinBcryptLimit(value)) {
            throw new BusinessException(400, "Mật khẩu không được vượt quá 72 byte UTF-8.");
        }
    }
}
