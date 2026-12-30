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

    private static final String PROD_URL="jdbc:mysql://127.0.0.1:4307/ess_mvc_prod?sslMode=VERIFY_IDENTITY&tlsVersions=TLSv1.3&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8";

    private UserService.ProductionSettings prodSettings(boolean provision,String file) {
        return new UserService.ProductionSettings("named-operator","operator@example.test",
                "Named Operator",file,provision,true,PROD_URL);
    }

    private jakarta.persistence.EntityManager productionEntityManager;

    private org.hibernate.Session mockBootstrapStorage() {
        productionEntityManager=mock(jakarta.persistence.EntityManager.class);
        var session=mock(org.hibernate.Session.class);
        when(productionEntityManager.unwrap(org.hibernate.Session.class)).thenReturn(session);
        return session;
    }

    @Test void productionReleaseMatchesImmutableInventoryAndFlywayLineChecksums() {
        assertEquals(32,UserService.ProductionRelease.migrations().size());
        assertFalse(UserService.ProductionRelease.migrations().containsKey(9));
        assertEquals(108,UserService.ProductionRelease.seeds().identifiers().size());
        assertFalse(UserService.ProductionRelease.seeds().fingerprints().isEmpty());
        assertEquals(UserService.ProductionRelease.sqlChecksum("one\ntwo\n"),
                UserService.ProductionRelease.sqlChecksum("\uFEFFone\r\ntwo\r\n"));
        var ledger=new java.util.ArrayList<>(UserService.ProductionRelease.migrations().values());
        assertDoesNotThrow(()->UserService.ProductionRelease.requireLedger(ledger));
        var first=ledger.getFirst();
        ledger.set(0,new UserService.MigrationWitness(first.version(),first.script(),first.checksum()+1,"SQL",true));
        assertThrows(IllegalStateException.class,()->UserService.ProductionRelease.requireLedger(ledger));
    }

    @Test void productionStorageMismatchRejectsBeforeNamespaceOrMutation() throws Exception {
        var session=mockBootstrapStorage();
        doThrow(new IllegalStateException("fixture mismatch")).when(session).doWork(any());
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(false,null),productionEntityManager));
        verifyNoInteractions(userRepository,authSessions,passwordEncoder);
        verify(roleRepository,never()).lockAccountIdentifierNamespace();
    }

    @Test void productionReservedChangedCredentialAbortsBeforeWrites() {
        var session=mockBootstrapStorage();
        var seed=User.builder().id(17L).username("admin").email("fixture@example.test")
                .passwordHash("changed-fixture").role(sampleRole).build();
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of(seed.getId()));
        when(userRepository.findByIdForUpdate(seed.getId())).thenReturn(Optional.of(seed));
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(false,null),productionEntityManager));
        assertFalse(seed.isLocked());
        verify(userRepository,never()).save(any());
        verify(userRepository,never()).saveAndFlush(any());
        verifyNoInteractions(authSessions,passwordEncoder);
        var order=inOrder(session,roleRepository,userRepository);
        order.verify(session).doWork(any());order.verify(roleRepository).lockAccountIdentifierNamespace();
        order.verify(userRepository).findProductionSeedCandidateIds(any(),any());
        order.verify(userRepository).findByIdForUpdate(seed.getId());
    }

    @Test void productionExistingAdministratorMustNotBeLockedOrReplaced() {
        mockBootstrapStorage();
        sampleUser.setUsername("named-operator");
        sampleUser.setLocked(true);
        sampleUser.setLockedUntil(LocalDateTime.now().plusMinutes(5));
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of(sampleUser));
        when(userRepository.findByIdForUpdate(sampleUser.getId())).thenReturn(Optional.of(sampleUser));
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(true,"invalid-file"),productionEntityManager));
        verifyNoInteractions(passwordEncoder,authSessions);
        verify(userRepository,never()).save(any());
        verify(userRepository,never()).saveAndFlush(any());
    }

    @Test void productionRestartWithNamedAdministratorDoesNotReadFileResetOrDuplicate() {
        mockBootstrapStorage();
        sampleUser.setUsername("named-operator");
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of(sampleUser));
        when(userRepository.findByIdForUpdate(sampleUser.getId())).thenReturn(Optional.of(sampleUser));
        when(userRepository.countProductionEligibleAccountById(eq(sampleUser.getId()),any(),any())).thenReturn(1L);
        userService.prepareProductionAccounts(prodSettings(true,"intentionally-not-a-file"),productionEntityManager);
        verifyNoInteractions(passwordEncoder,authSessions);
        verify(userRepository,never()).save(any());
        verify(userRepository,never()).saveAndFlush(any());
        verify(userRepository).flush();
    }

    @Test void productionInitialAdministratorRequiresExplicitProvisionAndNoExistingNonseedAdmin() {
        mockBootstrapStorage();
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of());
        when(userRepository.countByRole_RoleName("ROLE_ADMIN")).thenReturn(1L);
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(true,null),productionEntityManager));
        verifyNoInteractions(passwordEncoder,authSessions);
        verify(userRepository,never()).saveAndFlush(any());
    }

    @Test void productionSeedRetirementIsOrderedAndRevokesSessions() throws Exception {
        mockBootstrapStorage();
        // Resource contains the original historical seed hash; never log or print it.
        String migration;
        try(var in=UserServiceTest.class.getResourceAsStream("/db/migration/V2__seed_exam_scheduling_data.sql")) {
            migration=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        var matcher=java.util.regex.Pattern.compile("\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53}").matcher(migration);
        assertTrue(matcher.find());
        User seed=User.builder().id(2L).username("admin").email("legacy@example.test")
                .passwordHash(matcher.group()).role(sampleRole).build();
        sampleUser.setUsername("named-operator");
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of(2L));
        when(userRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(seed));
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of(sampleUser));
        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleUser));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("retired-random-fixture");
        when(userRepository.countProductionEligibleAccountById(eq(sampleUser.getId()),any(),any())).thenReturn(1L);
        userService.prepareProductionAccounts(prodSettings(false,null),productionEntityManager);
        assertTrue(seed.isLocked());
        assertNull(seed.getLockedUntil());
        assertEquals(0,seed.getFailedAttempts());
        assertFalse(UserService.ProductionRelease.seedCredential(seed));
        verify(userRepository).save(seed);
        verify(authSessions).revokeForUser(2L);
        verify(userRepository,never()).save(sampleUser);
        verify(userRepository).flush();
        var annotation=UserService.class.getMethod("prepareProductionAccounts",UserService.ProductionSettings.class,jakarta.persistence.EntityManager.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(annotation);
        assertEquals(org.springframework.transaction.annotation.Isolation.READ_COMMITTED,annotation.isolation());
    }

    @Test void productionInitialAdministratorCreatesOnceFromExplicitProtectedSecret(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        mockBootstrapStorage();
        var passwordFile=temp.resolve("one-time");
        byte[] random=new byte[32];new java.security.SecureRandom().nextBytes(random);
        java.nio.file.Files.writeString(passwordFile,java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random));
        java.util.Arrays.fill(random,(byte)0);
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of());
        when(userRepository.findLoginCandidatesIn(any())).thenReturn(List.of());
        when(roleRepository.findByRoleName("ROLE_ADMIN")).thenReturn(Optional.of(sampleRole));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-admin-hash-fixture");
        when(userRepository.countCrossColumnLoginConflicts(any())).thenReturn(0L);
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(invocation -> {
            User u=invocation.getArgument(0);u.setId(77L);return u;
        });
        when(userRepository.countProductionEligibleAccountById(eq(77L),any(),any())).thenReturn(1L);
        userService.prepareProductionAccounts(prodSettings(true,passwordFile.toString()),productionEntityManager);
        var capture=org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(capture.capture());
        User created=capture.getValue();
        assertEquals("named-operator",created.getUsername());
        assertFalse(created.isLocked());
        assertEquals("ROLE_ADMIN",created.getRole().getRoleName());
        assertEquals("new-admin-hash-fixture",created.getPasswordHash());
        verify(userRepository).flush();
    }


    @Test void productionInitialAdministratorDatabaseCollationAliasRollsBackBeforeRetiringSeed(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        mockBootstrapStorage();
        var passwordFile=temp.resolve("one-time");
        byte[] entropy=new byte[32]; new java.security.SecureRandom().nextBytes(entropy);
        java.nio.file.Files.writeString(passwordFile,java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(entropy));
        java.util.Arrays.fill(entropy,(byte)0);
        // Even an empty provisioned namespace may admit a string Java does not classify as reserved.
        // DB positive eligibility is authoritative after the candidate is flushed.
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of());
        when(userRepository.findLoginCandidatesIn(any())).thenReturn(List.of());
        when(roleRepository.findByRoleName("ROLE_ADMIN")).thenReturn(Optional.of(sampleRole));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("fresh-admin-hash-fixture");
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(invocation -> {
            User u=invocation.getArgument(0);u.setId(77L);return u;
        });
        when(userRepository.countProductionEligibleAccountById(eq(77L),any(),any())).thenReturn(0L);
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(true,passwordFile.toString()),productionEntityManager));
        verify(userRepository).saveAndFlush(any(User.class));
        verify(userRepository).countProductionEligibleAccountById(eq(77L),any(),any());
        verify(userRepository,never()).save(any());
        verify(userRepository,never()).flush();
        verifyNoInteractions(authSessions);
    }

    @Test void productionExistingNamedAdministratorWithDatabaseCollationAliasRejectsBeforeMutation() {
        mockBootstrapStorage();
        sampleUser.setUsername("named-operator");
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of(sampleUser));
        when(userRepository.findByIdForUpdate(sampleUser.getId())).thenReturn(Optional.of(sampleUser));
        when(userRepository.countProductionEligibleAccountById(eq(sampleUser.getId()),any(),any())).thenReturn(0L);
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(false,null),productionEntityManager));
        verify(userRepository,never()).saveAndFlush(any());
        verify(userRepository,never()).save(any());
        verifyNoInteractions(authSessions,passwordEncoder);
    }

    @Test void productionInitialAdministratorRejectsNoncanonicalSecretPath(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        mockBootstrapStorage();
        var secret=temp.resolve("one-time");
        byte[] entropy=new byte[32]; new java.security.SecureRandom().nextBytes(entropy);
        java.nio.file.Files.writeString(secret,java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(entropy));
        java.util.Arrays.fill(entropy,(byte)0);
        var noncanonical=temp.resolve("..").resolve(temp.getFileName()).resolve("one-time");
        assertEquals(secret,noncanonical.normalize());
        when(userRepository.findProductionSeedCandidateIds(any(),any())).thenReturn(List.of());
        when(userRepository.findLoginCandidates("named-operator")).thenReturn(List.of());
        when(userRepository.findLoginCandidatesIn(any())).thenReturn(List.of());
        when(roleRepository.findByRoleName("ROLE_ADMIN")).thenReturn(Optional.of(sampleRole));
        assertThrows(IllegalStateException.class,()->userService.prepareProductionAccounts(prodSettings(true,noncanonical.toString()),productionEntityManager));
        verifyNoInteractions(passwordEncoder,authSessions);
        verify(userRepository,never()).saveAndFlush(any());
    }
}

