package com.ess.modules.auth.service;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final int LOCK_TIME_DURATION_MINUTES = 15;

    private final UserRepository userRepository;
    private final AuthSessionService authSessions;

    @Transactional(readOnly = true)
    public boolean isPermanentlyLocked(String username) {
        Optional<User> userOpt = userRepository.findByUsernameOrEmail(username);
        if (userOpt.isEmpty()) {
            return false;
        }
        User user = userOpt.get();
        return user.isLocked() && user.getLockedUntil() == null;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean isBlocked(String username) {
        return userRepository.findByUsernameOrEmailForUpdate(username)
                .map(this::isBlockedLockedUser).orElse(false);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean isBlockedById(Long userId) {
        return userRepository.findByIdForUpdate(userId).map(this::isBlockedLockedUser).orElse(false);
    }

    private boolean isBlockedLockedUser(User user) {
        if (!user.isLocked() || user.getLockedUntil() == null) {
            return false;
        }

        LocalDateTime lockedUntil = user.getLockedUntil();

        // Tự động mở khóa (Auto Unlock) nếu đã qua 15 phút
        if (!LocalDateTime.now().isBefore(lockedUntil)) {
            authSessions.revokeForUser(user.getId());
            user.setLocked(false);
            user.setLockedUntil(null);
            user.setFailedAttempts(0);
            userRepository.save(user);
            log.info("Tài khoản '{}' đã được tự động mở khóa sau {} phút", user.getUsername(), LOCK_TIME_DURATION_MINUTES);
            return false;
        }

        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void loginFailed(String username) {
        userRepository.findByUsernameOrEmailForUpdate(username).ifPresent(this::recordFailure);
    }

    /** Count the password check against the exact account resolved at admission. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void loginFailedById(Long userId) {
        userRepository.findByIdForUpdate(userId).ifPresent(this::recordFailure);
    }

    private void recordFailure(User user) {
        LocalDateTime now = LocalDateTime.now();
        if (user.isLocked()) {
            LocalDateTime until = user.getLockedUntil();
            if (until == null || now.isBefore(until)) return;
            authSessions.revokeForUser(user.getId());
            user.setLocked(false);
            user.setLockedUntil(null);
            user.setFailedAttempts(0);
        }
        int attempts = user.getFailedAttempts() + 1;
        user.setFailedAttempts(attempts);

        if (attempts >= MAX_FAILED_ATTEMPTS) {
            user.setLocked(true);
            user.setLockedUntil(now.plusMinutes(LOCK_TIME_DURATION_MINUTES));
            authSessions.revokeForUser(user.getId());
            log.warn("Tài khoản '{}' đã bị tạm khóa 15 phút do nhập sai 5 lần liên tiếp", user.getUsername());
        }

        userRepository.save(user);
    }

    public long getRemainingLockMinutes(String username) {
        return userRepository.findByUsernameOrEmail(username).map(this::remainingLockMinutes).orElse(0L);
    }

    public long getRemainingLockMinutesById(Long userId) {
        return userRepository.findById(userId).map(this::remainingLockMinutes).orElse(0L);
    }

    private long remainingLockMinutes(User user) {
        if (user.getLockedUntil() != null) {
            Duration duration = Duration.between(LocalDateTime.now(), user.getLockedUntil());
            if (duration.isNegative() || duration.isZero()) {
                return 0;
            }
            long ceilMinutes = (duration.toSeconds() + 59) / 60;
            return Math.min(LOCK_TIME_DURATION_MINUTES, Math.max(1, ceilMinutes));
        }
        return 0;
    }
}

