package com.ess.modules.auth.service;

/** An independent transport-peer limit, not a statement about the submitted account. */
public final class LoginIpThrottledException extends RuntimeException {
    private final long retryAfterSeconds;

    public LoginIpThrottledException(long retryAfterSeconds) {
        super("Có quá nhiều lần đăng nhập không thành công. Vui lòng thử lại sau.");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
