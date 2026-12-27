package com.ess.modules.auth.service;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LoginAttemptServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuthSessionService authSessions;

    @InjectMocks
    private LoginAttemptService loginAttemptService;

    private User sampleUser;

    @BeforeEach
    void setUp() {
        sampleUser = User.builder()
                .id(1L)
                .username("testuser")
                .passwordHash("hashed_pass")
                .failedAttempts(0)
                .isLocked(false)
                .build();
    }

    @Test
    @DisplayName("Tài khoản bình thường không bị khóa -> isBlocked trả về false")
    void testIsBlocked_WhenUserNotLocked_ReturnsFalse() {
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));

        boolean blocked = loginAttemptService.isBlocked("testuser");

        assertFalse(blocked);
    }

    @Test
    @DisplayName("Tài khoản đang bị khóa và chưa hết thời gian 15 phút -> isBlocked trả về true (kể cả qua email)")
    void testIsBlocked_WhenUserLockedAndWithin15Min_ReturnsTrue() {
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(10));
        when(userRepository.findByUsernameOrEmailForUpdate("testuser@qnu.edu.vn")).thenReturn(Optional.of(sampleUser));

        boolean blocked = loginAttemptService.isBlocked("testuser@qnu.edu.vn");

        assertTrue(blocked);
    }

    @Test
    @DisplayName("Tài khoản bị khóa nhưng đã hết 15 phút -> Tự động mở khóa (Auto Unlock) và trả về false")
    void testIsBlocked_WhenLockTimeExpired_AutoUnlocksAndReturnsFalse() {
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(LocalDateTime.now().minusMinutes(1));
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.save(any(User.class))).thenReturn(sampleUser);

        boolean blocked = loginAttemptService.isBlocked("testuser");

        assertFalse(blocked);
        assertFalse(sampleUser.isLocked());
        assertNull(sampleUser.getLockedUntil());
        assertEquals(0, sampleUser.getFailedAttempts());
        verify(userRepository, times(1)).save(sampleUser);
    }

    @Test
    @DisplayName("Đăng nhập sai dưới 5 lần -> Tăng failedAttempts nhưng chưa khóa")
    void testLoginFailed_WhenAttemptsLessThan5_IncrementsFailedAttempts() {
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));

        loginAttemptService.loginFailed("testuser");

        assertEquals(1, sampleUser.getFailedAttempts());
        assertFalse(sampleUser.isLocked());
        verify(userRepository, times(1)).save(sampleUser);
    }

    @Test
    @DisplayName("Đăng nhập sai đạt ngưỡng 5 lần liên tiếp -> Tự động khóa tài khoản và đặt thời gian mở khóa sau 15 phút")
    void testLoginFailed_WhenAttemptsReach5_LocksAccountFor15Minutes() {
        sampleUser.setFailedAttempts(4);
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));

        loginAttemptService.loginFailed("testuser");

        assertEquals(5, sampleUser.getFailedAttempts());
        assertTrue(sampleUser.isLocked());
        assertNotNull(sampleUser.getLockedUntil());
        assertTrue(sampleUser.getLockedUntil().isAfter(LocalDateTime.now()));
        verify(userRepository, times(1)).save(sampleUser);
    }

    @Test
    void failedPasswordCountsAndLocksTheExactAccountWithoutAliasResolution() {
        sampleUser.setFailedAttempts(4);
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));

        loginAttemptService.loginFailedById(1L);

        assertEquals(5, sampleUser.getFailedAttempts());
        assertTrue(sampleUser.isLocked());
        assertNotNull(sampleUser.getLockedUntil());
        verify(authSessions).revokeForUser(1L);
        verify(userRepository, never()).findByUsernameOrEmailForUpdate(anyString());
        verify(userRepository).save(sampleUser);
    }

    @Test
    void activeTemporaryLockKeepsTheOriginalExpiry() {
        var originalExpiry = LocalDateTime.now().plusMinutes(9);
        sampleUser.setFailedAttempts(5);
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(originalExpiry);
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));

        loginAttemptService.loginFailed("testuser");

        assertEquals(5, sampleUser.getFailedAttempts());
        assertEquals(originalExpiry, sampleUser.getLockedUntil());
        verify(userRepository, never()).save(any());
    }

    @Test
    void permanentAdministrativeLockCannotBeClearedByAnAuthenticationOutcome() {
        sampleUser.setLocked(true);
        when(userRepository.findByUsernameOrEmailForUpdate("testuser")).thenReturn(Optional.of(sampleUser));

        loginAttemptService.loginFailed("testuser");

        assertTrue(sampleUser.isLocked());
        assertNull(sampleUser.getLockedUntil());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("[ESS-72] Thời gian khóa còn lại bị MySQL làm tròn lên quá 15 phút -> Luôn giới hạn tối đa 15 phút")
    void testGetRemainingLockMinutes_WhenRoundedAbove15Min_CapsAtLockDuration() {
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(15).plusNanos(800_000_000L));
        when(userRepository.findByUsernameOrEmail("testuser")).thenReturn(Optional.of(sampleUser));

        long remaining = loginAttemptService.getRemainingLockMinutes("testuser");

        assertEquals(LoginAttemptService.LOCK_TIME_DURATION_MINUTES, remaining);
    }

    @Test
    @DisplayName("[ESS-72] Thời gian khóa còn dưới 1 phút -> Làm tròn lên 1 phút; hết hạn -> Trả về 0")
    void testGetRemainingLockMinutes_HandlesSubMinuteAndExpiredLock() {
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(LocalDateTime.now().plusSeconds(30));
        when(userRepository.findByUsernameOrEmail("testuser")).thenReturn(Optional.of(sampleUser));

        assertEquals(1, loginAttemptService.getRemainingLockMinutes("testuser"));

        sampleUser.setLockedUntil(LocalDateTime.now().minusSeconds(5));
        assertEquals(0, loginAttemptService.getRemainingLockMinutes("testuser"));
    }
}

