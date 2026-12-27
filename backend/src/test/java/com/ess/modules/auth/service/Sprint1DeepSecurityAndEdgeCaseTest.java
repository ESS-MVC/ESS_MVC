package com.ess.modules.auth.service;

import com.ess.modules.auth.service.AuthSessionRestoreGate;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Bộ kiểm thử chuyên sâu toàn diện các tính năng và ca biên ngầm của Khôi trong
 * Sprint 1:
 * - Authentication & Token Security (ESS-68, ESS-71)
 * - Brute-force Lockout & Auto Unlock 15 phút (ESS-72, BUG-INT-01, BUG-INT-03)
 * - Authentication requires an existing User record (issue #62)
 * - User Management, Khóa thủ công & Reset mật khẩu (ESS-69, ESS-77, ESS-80)
 */
@ExtendWith(MockitoExtension.class)
class Sprint1DeepSecurityAndEdgeCaseTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthSessionService authSessions;

    @Mock
    private AuthSessionRestoreGate restoreGate;

    @Mock
    private LoginAttemptService loginAttemptService;

    @InjectMocks
    private AuthService authService;

    @InjectMocks
    private UserService userService;

    private User adminUser;
    private Role adminRole;
    private Role teacherRole;

    @BeforeEach
    void setUp() {
        adminRole = new Role(1L, "ROLE_ADMIN");
        teacherRole = new Role(3L, "ROLE_TEACHER");

        adminUser = User.builder()
                .id(1L)
                .username("admin")
                .passwordHash("$2a$10$encodedPassword")
                .fullName("Quản trị viên Hệ thống")
                .email("admin@qnu.edu.vn")
                .role(adminRole)
                .failedAttempts(0)
                .isLocked(false)
                .build();
    }

    // =========================================================================
    // 1. KIỂM THỬ XÁC THỰC & ĐĂNG NHẬP (AUTH & TOKEN LIFECYCLE)
    // =========================================================================
    @Nested
    @DisplayName("1. Kiểm thử Luồng Đăng nhập & Các ca biên ngầm")
    class AuthenticationEdgeCases {

        @Test
        @DisplayName("[EDGE-01] Đăng nhập với body null hoặc rỗng -> Ném BadCredentialsException lập tức")
        void testLogin_NullOrEmptyBody_ThrowsException() {
            assertThrows(BadCredentialsException.class, () -> authService.authenticateUser(null));
            assertThrows(BadCredentialsException.class, () -> authService.authenticateUser(new LoginDTO("", "123456")));
            assertThrows(BadCredentialsException.class, () -> authService.authenticateUser(new LoginDTO("admin", "")));
            assertThrows(BadCredentialsException.class, () -> authService.authenticateUser(new LoginDTO("   ", "   ")));
            verify(userRepository, never()).findByUsernameOrEmail(anyString());
        }

        @Test
        @DisplayName("[EDGE-02] Tự động trim khoảng trắng thừa ở username đăng nhập ('  admin  ' -> 'admin')")
        void testLogin_TrimsUsernameWhitespace() {
            LoginDTO loginDTO = new LoginDTO("   admin   ", "123456");

            when(loginAttemptService.isBlocked("admin")).thenReturn(false);
            when(userRepository.findByUsernameOrEmail("admin")).thenReturn(Optional.of(adminUser));
            when(passwordEncoder.matches("123456", adminUser.getPasswordHash())).thenReturn(true);
            when(authSessions.issueForLogin(adminUser.getId(), adminUser.getPasswordHash())).thenReturn(
                    TokenDTO.builder().accessToken("access_token").refreshToken("refresh_token").expiresIn(3600L).build());

            TokenDTO result = authService.authenticateUser(loginDTO);

            assertNotNull(result);
            assertEquals("access_token", result.getAccessToken());
            verify(authSessions).issueForLogin(adminUser.getId(), adminUser.getPasswordHash());
        }

        @Test
        @DisplayName("[EDGE-03] Tài khoản bị Admin khóa vĩnh viễn (lockedUntil=null) -> Ném LockedException với thông báo chuẩn (BUG-INT-03)")
        void testLogin_PermanentlyLockedUser_ThrowsCorrectMessage() {
            LoginDTO loginDTO = new LoginDTO("admin", "123456");

            when(loginAttemptService.isPermanentlyLocked("admin")).thenReturn(true);

            LockedException ex = assertThrows(LockedException.class, () -> authService.authenticateUser(loginDTO));
            assertTrue(ex.getMessage().contains("khóa vĩnh viễn"));
            assertFalse(ex.getMessage().contains("0 phút"));
            verify(userRepository, never()).findByUsernameOrEmail(anyString());
        }

        @Test
        @DisplayName("[EDGE-04] Dùng Access Token để gọi endpoint Refresh Token -> Chặn và ném BadCredentialsException")
        void testRefreshToken_PassingAccessToken_ThrowsException() {
            when(authSessions.refresh("fake_access_token")).thenThrow(new BadCredentialsException("invalid access type"));

            assertThrows(BadCredentialsException.class, () -> authService.refreshAccessToken("fake_access_token"));
        }

        @Test
        @DisplayName("[EDGE-05] Cấp mới token khi tài khoản vừa bị khóa -> Chặn và ném LockedException")
        void testRefreshToken_WhenUserLocked_ThrowsLockedException() {
            adminUser.setLocked(true);
            when(authSessions.refresh("valid_refresh_token")).thenThrow(new LockedException("locked account"));

            assertThrows(LockedException.class, () -> authService.refreshAccessToken("valid_refresh_token"));
        }
    }

    @Nested
    @DisplayName("2. Sign-in requires a provisioned account")
    class LecturerProvisioningPolicy {
        @Test
        void lecturerCodeWithoutUserDoesNotCreateAccount() {
            refusesAndLeavesNoAccount("qa-gv-no-account");
        }

        @Test
        void lecturerEmailWithoutUserDoesNotCreateAccount() {
            refusesAndLeavesNoAccount("qa-gv-no-account@example.test");
        }

        @Test
        void unknownIdentifierUsesTheSameDenialAndDoesNotIssue() {
            refusesAndLeavesNoAccount("qa-unmapped");
        }

        private void refusesAndLeavesNoAccount(String identifier) {
            when(userRepository.findByUsernameOrEmail(identifier)).thenReturn(Optional.empty());
            assertThrows(BadCredentialsException.class,
                    () -> authService.authenticateUser(new LoginDTO(identifier, "synthetic-unmatched-value")));
            verify(loginAttemptService).loginFailed(identifier);
            verify(userRepository, never()).save(any(User.class));
            verifyNoInteractions(passwordEncoder, authSessions);
        }
    }

    // =========================================================================
    // 3. KIỂM THỬ PHÒNG VỆ BRUTE-FORCE LOCKOUT (ESS-72)
    // =========================================================================
    @Nested
    @DisplayName("3. Kiểm thử Phòng vệ Brute-force & Khóa 15 phút (ESS-72)")
    class BruteForceProtectionTests {

        @Test
        @DisplayName("[BF-01] Đăng nhập khi tài khoản đang trong thời hạn bị khóa 15 phút -> Chặn ngay cả khi nhập đúng mật khẩu")
        void testLogin_WhileTemporarilyLocked_BlockedEvenWithCorrectPassword() {
            LoginDTO loginDTO = new LoginDTO("admin", "123456");

            when(loginAttemptService.isPermanentlyLocked("admin")).thenReturn(false);
            when(loginAttemptService.isBlocked("admin")).thenReturn(true);
            when(loginAttemptService.getRemainingLockMinutes("admin")).thenReturn(12L);

            LockedException ex = assertThrows(LockedException.class, () -> authService.authenticateUser(loginDTO));
            assertTrue(ex.getMessage().contains("Vui lòng thử lại sau 12 phút"));
            verify(userRepository, never()).findByUsernameOrEmail(anyString());
            verify(passwordEncoder, never()).matches(anyString(), anyString());
        }

        @Test
        @DisplayName("[BF-02] Đăng nhập sai mật khẩu -> Gọi loginFailed để tăng số lần đếm vi phạm")
        void testLogin_WrongPassword_CallsLoginFailed() {
            LoginDTO loginDTO = new LoginDTO("admin", "wrong_pass");

            when(loginAttemptService.isPermanentlyLocked("admin")).thenReturn(false);
            when(loginAttemptService.isBlocked("admin")).thenReturn(false);
            when(userRepository.findByUsernameOrEmail("admin")).thenReturn(Optional.of(adminUser));
            when(passwordEncoder.matches("wrong_pass", adminUser.getPasswordHash())).thenReturn(false);

            assertThrows(BadCredentialsException.class, () -> authService.authenticateUser(loginDTO));
            verify(loginAttemptService).loginFailedById(adminUser.getId());
        }
    }

    // =========================================================================
    // 4. KIỂM THỬ QUẢN LÝ NGƯỜI DÙNG & RESET MẬT KHẨU (ESS-69, ESS-77, ESS-80)
    // =========================================================================
    @Nested
    @DisplayName("4. Kiểm thử Quản lý Người dùng & Reset Mật khẩu (ESS-69, ESS-80)")
    class UserManagementEdgeCases {

        @Test
        @DisplayName("[USER-01] Chặn tạo tài khoản nếu email đã có tài khoản khác dùng")
        void testCreateUser_DuplicateEmail_Fails() {
            CreateUserDTO dto = CreateUserDTO.builder()
                    .username("unique_code")
                    .fullName("Nguyễn Văn X")
                    .email("admin@qnu.edu.vn")
                    .password("123456")
                    .roleName("ROLE_TEACHER")
                    .build();

            when(userRepository.existsByUsername("unique_code")).thenReturn(false);
            when(userRepository.existsByEmail("admin@qnu.edu.vn")).thenReturn(true);

            when(roleRepository.lockAccountIdentifierNamespace()).thenReturn(Optional.of(adminRole));
            assertThrows(com.ess.common.exception.BusinessException.class, () -> userService.createUser(dto));
        }

        @Test
        @DisplayName("[USER-02] Explicit reset unlocks and retires sessions")
        void testResetPassword_ExplicitPasswordAndUnlocksAccount() {
            adminUser.setLocked(true);
            adminUser.setFailedAttempts(5);
            adminUser.setLockedUntil(LocalDateTime.now().plusMinutes(15));

            when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(adminUser));
            when(passwordEncoder.encode("SyntheticNew#2026")).thenReturn("hashed_explicit");

            userService.resetPassword(1L, "SyntheticNew#2026");

            assertEquals("hashed_explicit", adminUser.getPasswordHash());
            assertFalse(adminUser.isLocked());
            assertEquals(0, adminUser.getFailedAttempts());
            assertNull(adminUser.getLockedUntil());
            verify(userRepository).save(adminUser);
            verify(authSessions).revokeForUser(1L);
        }

        @Test
        @DisplayName("[USER-03] Mở khóa tài khoản thủ công (isLocked=false) -> Reset cả failedAttempts và lockedUntil")
        void testUnlockUser_ResetsLockoutCounters() {
            adminUser.setLocked(true);
            adminUser.setFailedAttempts(5);
            adminUser.setLockedUntil(LocalDateTime.now().plusMinutes(10));

            when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(adminUser));

            userService.lockOrUnlockUser(1L, false);

            assertFalse(adminUser.isLocked());
            assertEquals(0, adminUser.getFailedAttempts());
            assertNull(adminUser.getLockedUntil());
            verify(userRepository).save(adminUser);
        }
    }
}
