package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthSessionService authSessions;

    @Mock
    private FacultyRepository facultyRepository;

    @InjectMocks
    private UserService userService;

    private User sampleUser;
    private Role sampleRole;

    @BeforeEach
    void setUp() {
        sampleRole = new Role(1L, "ROLE_ADMIN");
        lenient().when(roleRepository.lockAccountIdentifierNamespace()).thenReturn(Optional.of(sampleRole));
        sampleUser = User.builder()
                .id(1L)
                .username("gv_khoi")
                .passwordHash("encoded_pass")
                .fullName("Trương Văn Khôi")
                .email("khoi@qnu.edu.vn")
                .role(sampleRole)
                .isLocked(false)
                .failedAttempts(0)
                .build();
    }

    @Test
    @DisplayName("Lấy danh sách người dùng có phân trang thành công")
    void testGetAllUsers_Paginated_Success() {
        PageRequest pageRequest = PageRequest.of(0, 10);
        Page<User> pagedUsers = new PageImpl<>(Collections.singletonList(sampleUser));
        when(userRepository.findAll(pageRequest)).thenReturn(pagedUsers);

        Page<UserDTO> result = userService.getAllUsers(null, null, pageRequest);

        assertNotNull(result);
        assertEquals(1, result.getTotalElements());
        assertEquals("gv_khoi", result.getContent().get(0).getUsername());
    }

    @Test
    void facultySearchUsesCatalogIdentityAndNormalizesLegacyCriteria() {
        PageRequest page = PageRequest.of(0, 5);
        when(facultyRepository.findByCodeIgnoreCase("cntt"))
                .thenReturn(Optional.of(new Faculty(1L, "CNTT", "Công nghệ Thông tin")));
        when(userRepository.searchUsersInFaculty("ROLE_TEACHER", "Exam", 1L, "Công nghệ Thông tin", page))
                .thenReturn(new PageImpl<>(Collections.singletonList(sampleUser), page, 1));
        Page<UserDTO> result = userService.getUsersInFaculty("TEACHER", " Exam ", " cntt ", page);
        assertEquals(1, result.getTotalElements());
        assertEquals(sampleUser.getUsername(), result.getContent().get(0).getUsername());
        verifyNoMoreInteractions(facultyRepository);
    }

    @Test
    void unknownFacultyCannotFallBackToUnfilteredUserList() {
        PageRequest page = PageRequest.of(0, 5);
        when(facultyRepository.findByCodeIgnoreCase("missing")).thenReturn(Optional.empty());
        assertEquals(400, assertThrows(BusinessException.class,
                () -> userService.getUsersInFaculty(null, null, "missing", page)).getCode());
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Tạo mới tài khoản người dùng thành công với dữ liệu hợp lệ")
    void testCreateUser_Success() {
        CreateUserDTO dto = CreateUserDTO.builder()
                .username("new_user")
                .password("password123")
                .fullName("Nguyễn Văn A")
                .email("nva@qnu.edu.vn")
                .roleName("ROLE_TEACHER")
                .build();

        Role teacherRole = new Role(3L, "ROLE_TEACHER");

        when(userRepository.existsByUsername("new_user")).thenReturn(false);
        when(userRepository.existsByEmail("nva@qnu.edu.vn")).thenReturn(false);
        when(roleRepository.findByRoleName("ROLE_TEACHER")).thenReturn(Optional.of(teacherRole));
        when(passwordEncoder.encode("password123")).thenReturn("encoded_pass_123");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(2L);
            return u;
        });

        UserDTO created = userService.createUser(dto);

        assertNotNull(created);
        assertEquals("new_user", created.getUsername());
        assertEquals("nva@qnu.edu.vn", created.getEmail());
        assertEquals("ROLE_TEACHER", created.getRole());
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    @DisplayName("Chặn tạo tài khoản khi trùng Username -> Ném BusinessException")
    void testCreateUser_DuplicateUsername_ThrowsException() {
        CreateUserDTO dto = CreateUserDTO.builder()
                .username("gv_khoi")
                .password("123456")
                .fullName("Trùng tên")
                .email("other@qnu.edu.vn")
                .roleName("ROLE_TEACHER")
                .build();

        when(userRepository.existsByUsername("gv_khoi")).thenReturn(true);

        assertThrows(BusinessException.class, () -> userService.createUser(dto));
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Chặn tạo tài khoản khi trùng Email -> Ném BusinessException")
    void testCreateUser_DuplicateEmail_ThrowsException() {
        CreateUserDTO dto = CreateUserDTO.builder()
                .username("unique_user")
                .password("123456")
                .fullName("Trùng Email")
                .email("khoi@qnu.edu.vn")
                .roleName("ROLE_TEACHER")
                .build();

        when(userRepository.existsByUsername("unique_user")).thenReturn(false);
        when(userRepository.existsByEmail("khoi@qnu.edu.vn")).thenReturn(true);

        assertThrows(BusinessException.class, () -> userService.createUser(dto));
        verify(userRepository, never()).save(any());
    }

    @Test
    void rejectsCreateWhenUsernameIsAnotherAccountsEmail() {
        var dto = CreateUserDTO.builder().username("  QA-Collision@example.test  ")
                .email("qa-new@example.test").password("synthetic-password").fullName("QA user")
                .roleName("ROLE_TEACHER").build();
        when(userRepository.findLoginCandidates("QA-Collision@example.test")).thenReturn(List.of(
                User.builder().id(2L).username("qa-other").email("qa-collision@example.test").build()));
        assertEquals(409, assertThrows(BusinessException.class, () -> userService.createUser(dto)).getCode());
        verify(userRepository, never()).save(any(User.class));
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    void rejectsCreateWhenEmailIsAnotherAccountsUsername() {
        var dto = CreateUserDTO.builder().username("qa-new").email("qa-collision@example.test")
                .password("synthetic-password").fullName("QA user").roleName("ROLE_TEACHER").build();
        when(userRepository.findLoginCandidates("qa-new")).thenReturn(List.of());
        when(userRepository.findLoginCandidates("qa-collision@example.test")).thenReturn(List.of(
                User.builder().id(2L).username("qa-collision@example.test").build()));
        assertEquals(409, assertThrows(BusinessException.class, () -> userService.createUser(dto)).getCode());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void rejectsChangedEmailThatMatchesAnotherAccount() {
        var dto = UpdateUserDTO.builder().fullName("Updated").email("qa-collision@example.test").build();
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(userRepository.findLoginCandidates("qa-collision@example.test")).thenReturn(List.of(
                User.builder().id(2L).username("qa-collision@example.test").build()));
        assertEquals(409, assertThrows(BusinessException.class, () -> userService.updateUser(1L, dto)).getCode());
        assertEquals("khoi@qnu.edu.vn", sampleUser.getEmail());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void allowsChangedEmailThatEqualsTheSameAccountsUsername() {
        sampleUser.setUsername("qa-same@example.test");
        var dto = UpdateUserDTO.builder().fullName("Updated").email("qa-same@example.test").build();
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(userRepository.findLoginCandidates("qa-same@example.test")).thenReturn(List.of(sampleUser));
        when(userRepository.save(sampleUser)).thenReturn(sampleUser);
        assertEquals("qa-same@example.test", userService.updateUser(1L, dto).getEmail());
        verify(userRepository).save(sampleUser);
    }

    @Test
    @DisplayName("Cập nhật thông tin người dùng và khóa tài khoản thành công")
    void testUpdateUser_Success() {
        UpdateUserDTO dto = UpdateUserDTO.builder()
                .fullName("Trương Văn Khôi - Updated")
                .email("khoi_new@qnu.edu.vn")
                .isLocked(true)
                .build();

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(userRepository.existsByEmail("khoi_new@qnu.edu.vn")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenReturn(sampleUser);

        UserDTO updated = userService.updateUser(1L, dto);

        assertNotNull(updated);
        assertEquals("Trương Văn Khôi - Updated", sampleUser.getFullName());
        assertTrue(sampleUser.isLocked());
        verify(userRepository, times(1)).save(sampleUser);
        verify(authSessions).revokeForUser(1L);
    }

    @Test
    void creationLocksRoleNamespaceBeforeCheckingIdentifiers() {
        var dto = CreateUserDTO.builder().username("qa-lock-order").email("qa-order@example.test")
                .password("fixture-password").fullName("QA").roleName("ROLE_ADMIN").build();
        when(userRepository.existsByUsername("qa-lock-order")).thenReturn(true);
        assertThrows(BusinessException.class, () -> userService.createUser(dto));
        var order = inOrder(roleRepository, userRepository);
        order.verify(roleRepository).lockAccountIdentifierNamespace();
        order.verify(userRepository).existsByUsername("qa-lock-order");
    }

    @Test
    void updateLocksRoleNamespaceBeforeUserRow() {
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        var dto = UpdateUserDTO.builder().fullName("QA").email("qa-order@example.test").build();
        assertThrows(com.ess.common.exception.ResourceNotFoundException.class, () -> userService.updateUser(1L, dto));
        var order = inOrder(roleRepository, userRepository);
        order.verify(roleRepository).lockAccountIdentifierNamespace();
        order.verify(userRepository).findByIdForUpdate(1L);
    }

    @Test
    void missingRoleNamespaceFailsBeforeAnyUserRead() {
        when(roleRepository.lockAccountIdentifierNamespace()).thenReturn(Optional.empty());
        var dto = CreateUserDTO.builder().username("qa-new").email("qa@example.test")
                .password("fixture-password").fullName("QA").roleName("ROLE_ADMIN").build();
        assertEquals(503, assertThrows(BusinessException.class, () -> userService.createUser(dto)).getCode());
        verifyNoInteractions(userRepository, passwordEncoder);
    }

    @Test
    void overlengthUtf8PasswordCreateAndResetRejectWithoutHashingOrMutation() {
        var invalid = "€".repeat(25);
        var dto = CreateUserDTO.builder().username("qa-new").email("qa@example.test")
                .password(invalid).fullName("QA").roleName("ROLE_ADMIN").build();
        assertEquals(400, assertThrows(BusinessException.class, () -> userService.createUser(dto)).getCode());
        verifyNoInteractions(userRepository, passwordEncoder);
        var originalHash = sampleUser.getPasswordHash();
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        assertEquals(400, assertThrows(BusinessException.class, () -> userService.resetPassword(1L, invalid)).getCode());
        assertEquals(originalHash, sampleUser.getPasswordHash());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(passwordEncoder, authSessions);
    }

    @Test
    @DisplayName("Explicit password reset unlocks and revokes the target account")
    void testResetPassword_Success() {
        sampleUser.setLocked(true);
        sampleUser.setFailedAttempts(5);
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.encode("SyntheticNew#2026")).thenReturn("encoded_explicit_pass");

        userService.resetPassword(1L, "SyntheticNew#2026");

        assertEquals("encoded_explicit_pass", sampleUser.getPasswordHash());
        assertFalse(sampleUser.isLocked());
        assertEquals(0, sampleUser.getFailedAttempts());
        assertNull(sampleUser.getLockedUntil());
        verify(userRepository, times(1)).save(sampleUser);
        verify(authSessions).revokeForUser(1L);
    }

    @Test
    void invalidResetDoesNotWriteOrRevoke() {
        sampleUser.setLocked(true);
        sampleUser.setFailedAttempts(5);
        var originalHash = sampleUser.getPasswordHash();
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        for (String invalid : new String[]{null, "      ", "short"}) {
            assertThrows(com.ess.common.exception.BusinessException.class, () -> userService.resetPassword(1L, invalid));
            assertEquals(originalHash, sampleUser.getPasswordHash());
            assertTrue(sampleUser.isLocked());
            assertEquals(5, sampleUser.getFailedAttempts());
        }
        verify(userRepository, never()).save(any());
        verifyNoInteractions(passwordEncoder, authSessions);
    }

    @Test
    @DisplayName("Tìm kiếm kết hợp cả role và keyword không bỏ sót keyword")
    void testGetAllUsers_CombinedRoleAndKeyword_FiltersWithBoth() {
        PageRequest pageRequest = PageRequest.of(0, 10);
        Page<User> pagedUsers = new PageImpl<>(Collections.singletonList(sampleUser));
        when(userRepository.searchUsers("ROLE_ADMIN", "khoi", pageRequest)).thenReturn(pagedUsers);

        Page<UserDTO> result = userService.getAllUsers("ADMIN", " khoi ", pageRequest);

        assertEquals(1, result.getTotalElements());
        verify(userRepository).searchUsers("ROLE_ADMIN", "khoi", pageRequest);
    }

    @Test
    @DisplayName("Khóa thủ công sau brute-force phải đặt lại lockedUntil = null để không bị tự mở khóa")
    void testLockOrUnlockUser_ManualLockAfterBruteForce_ClearsLockedUntil() {
        sampleUser.setLocked(true);
        sampleUser.setFailedAttempts(5);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(15));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));

        userService.lockOrUnlockUser(1L, true);

        assertTrue(sampleUser.isLocked());
        assertNull(sampleUser.getLockedUntil());
        verify(userRepository, times(1)).save(sampleUser);
        verify(authSessions).revokeForUser(1L);
    }

    @Test
    @DisplayName("Mở khóa tài khoản phải reset trạng thái khóa, số lần sai và lockedUntil")
    void testLockOrUnlockUser_Unlock_ResetsLockAndFailedAttempts() {
        sampleUser.setLocked(true);
        sampleUser.setFailedAttempts(5);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(15));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));

        userService.lockOrUnlockUser(1L, false);

        assertFalse(sampleUser.isLocked());
        assertEquals(0, sampleUser.getFailedAttempts());
        assertNull(sampleUser.getLockedUntil());
        verify(userRepository, times(1)).save(sampleUser);
        verify(authSessions).revokeForUser(1L);
    }

    @Test
    @DisplayName("Cập nhật user sang trạng thái khóa thủ công cũng phải xóa lockedUntil của brute-force")
    void testUpdateUser_ManualLockAfterBruteForce_ClearsLockedUntil() {
        sampleUser.setLocked(true);
        sampleUser.setFailedAttempts(5);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(15));
        UpdateUserDTO dto = UpdateUserDTO.builder()
                .fullName("Trương Văn Khôi")
                .email("khoi@qnu.edu.vn")
                .isLocked(true)
                .build();

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(userRepository.save(any(User.class))).thenReturn(sampleUser);

        userService.updateUser(1L, dto);

        assertTrue(sampleUser.isLocked());
        assertNull(sampleUser.getLockedUntil());
        verify(userRepository, times(1)).save(sampleUser);
        verify(authSessions).revokeForUser(1L);
    }
}

