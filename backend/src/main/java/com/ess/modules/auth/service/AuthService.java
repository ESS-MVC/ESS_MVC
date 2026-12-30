package com.ess.modules.auth.service;

import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import com.ess.common.exception.BusinessException;

import java.util.OptionalLong;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;


@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    // Syntactically valid BCrypt work factor matching the application's encoder. This is NOT an
    // account hash: matches() is called only for timing mitigation and its result is ignored.
    private static final String DUMMY_BCRYPT_HASH = "$2a$10$" + ".".repeat(53);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttemptService;
    private final AuthSessionService authSessions;
    private final AuthSessionRestoreGate restoreGate;
    private final LoginIpAttemptService ipAttempts;

    /**
     * Xác thực người dùng bằng username/email và password (BCrypt), cấp cặp JWT Access/Refresh Token.
     */
    /** Internal, non-HTTP callers do not supply transport metadata. */
    public TokenDTO authenticateUser(LoginDTO loginReq) {
        return authenticateWithinRestorePermit(loginReq, null);
    }

    public TokenDTO authenticateUser(LoginDTO loginReq, String servletPeer) {
        byte[] address = LoginPeerAddress.parse(servletPeer).orElseThrow(() ->
                new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "Không xác nhận được thông tin kết nối đăng nhập."));
        return authenticateWithinRestorePermit(loginReq, address);
    }

    private TokenDTO authenticateWithinRestorePermit(LoginDTO loginReq, byte[] address) {
        try (var permit = restoreGate.enterIssuance()) {
            return authenticateWithinAdmission(loginReq, address);
        }
    }

    private TokenDTO authenticateWithinAdmission(LoginDTO loginReq, byte[] address) {
        if (loginReq == null || !StringUtils.hasText(loginReq.getUsername()) || !StringUtils.hasText(loginReq.getPassword())) {
            throw new BadCredentialsException("Thông tin đăng nhập không chính xác");
        }
        if (address != null) rejectIpBlock(ipAttempts.retryAfter(address));
        String loginIdentifier = loginReq.getUsername().trim();

        // 1. Kiểm tra tài khoản có bị Admin vô hiệu hóa thủ công (khóa vĩnh viễn) không
        if (loginAttemptService.isPermanentlyLocked(loginIdentifier)) {
            consumeDummyPasswordWork(loginReq, address);
            recordIpFailure(address);
            throw new LockedException("Tài khoản đã bị quản trị viên khóa vĩnh viễn.");
        }

        // 2. Kiểm tra tài khoản có đang bị tạm khóa 15 phút do Brute-force không
        if (loginAttemptService.isBlocked(loginIdentifier)) {
            consumeDummyPasswordWork(loginReq, address);
            recordIpFailure(address);
            long remainingMinutes = loginAttemptService.getRemainingLockMinutes(loginIdentifier);
            throw new LockedException("Tài khoản đang bị tạm khóa. Vui lòng thử lại sau " + remainingMinutes + " phút.");
        }

        // Only an existing, explicitly provisioned account can authenticate (issue #62).
        User user = userRepository.findByUsernameOrEmail(loginIdentifier).orElse(null);

        if (user == null) {
            // Không để lộ tài khoản có tồn tại hay không
            consumeDummyPasswordWork(loginReq, address);
            loginAttemptService.loginFailed(loginIdentifier);
            recordIpFailure(address);
            throw new BadCredentialsException("Thông tin đăng nhập không chính xác");
        }

        // 4. Xác thực mật khẩu băm BCrypt
        String verifiedPasswordHash = user.getPasswordHash();
        if (!PasswordInputPolicy.isWithinBcryptLimit(loginReq.getPassword())
                || !passwordEncoder.matches(loginReq.getPassword(), verifiedPasswordHash)) {
            loginAttemptService.loginFailedById(user.getId());
            recordIpFailure(address);
            if (loginAttemptService.isBlockedById(user.getId())) {
                long remainingMinutes = loginAttemptService.getRemainingLockMinutesById(user.getId());
                throw new LockedException("Tài khoản đã bị tạm khóa do nhập sai " + LoginAttemptService.MAX_FAILED_ATTEMPTS +
                        " lần liên tiếp. Vui lòng thử lại sau " + remainingMinutes + " phút.");
            }
            throw new BadCredentialsException("Thông tin đăng nhập không chính xác");
        }

        // The issuance transaction makes the final account check and resets the attempt count.
        try {
            return address == null ? authSessions.issueForLogin(user.getId(), verifiedPasswordHash)
                    : authSessions.issueForLogin(user.getId(), verifiedPasswordHash, address);
        } catch (AuthenticationException rejected) {
            // Account state may have changed after verification; preserve the same peer failure
            // accounting for a denial at the final transactional issuance gate.
            recordIpFailure(address);
            throw rejected;
        }
    }

    private void consumeDummyPasswordWork(LoginDTO loginReq, byte[] address) {
        if (address != null && PasswordInputPolicy.isWithinBcryptLimit(loginReq.getPassword())) {
            passwordEncoder.matches(loginReq.getPassword(), DUMMY_BCRYPT_HASH);
        }
    }

    private void recordIpFailure(byte[] address) {
        if (address != null) rejectIpBlock(ipAttempts.recordFailure(address));
    }

    private static void rejectIpBlock(OptionalLong retryAfter) {
        retryAfter.ifPresent(seconds -> { throw new LoginIpThrottledException(seconds); });
    }

    /**
     * Cấp mới Access Token từ Refresh Token còn hạn.
     */
    public TokenDTO refreshAccessToken(String refreshToken) {
        try (var permit = restoreGate.enterIssuance()) {
            return authSessions.refresh(refreshToken);
        }
    }

    public void logout(String authHeader, String refreshToken) {
        authSessions.logout(authHeader, refreshToken);
    }
}
