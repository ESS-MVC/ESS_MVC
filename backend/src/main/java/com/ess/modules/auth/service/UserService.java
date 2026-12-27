package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthSessionService authSessions;
    private final FacultyRepository facultyRepository;

    public Page<UserDTO> getAllUsers(String role, String keyword, Pageable pageable) {
        String normalizedRole = normalizeListRole(role);
        String normalizedKeyword = normalizeKeyword(keyword);

        Page<User> users = (normalizedRole == null && normalizedKeyword == null)
                ? userRepository.findAll(pageable)
                : userRepository.searchUsers(normalizedRole, normalizedKeyword, pageable);
        return users.map(this::mapToDTO);
    }

    @Transactional(readOnly = true)
    public Page<UserDTO> getUsersInFaculty(String role, String keyword, String facultyCode, Pageable pageable) {
        String code = facultyCode.trim();
        if (code.isEmpty() || code.length() > 20) {
            throw new BusinessException("Mã khoa không hợp lệ");
        }
        Faculty faculty = facultyRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new BusinessException("Mã khoa không hợp lệ"));
        return userRepository.searchUsersInFaculty(normalizeListRole(role), normalizeKeyword(keyword),
                faculty.getId(), faculty.getName(), pageable).map(this::mapToDTO);
    }

    private static String normalizeListRole(String role) {
        return StringUtils.hasText(role) ? (role.startsWith("ROLE_") ? role : "ROLE_" + role) : null;
    }

    private static String normalizeKeyword(String keyword) {
        return StringUtils.hasText(keyword) ? keyword.trim() : null;
    }

    public UserStatisticsDTO getUserStatistics() {
        return UserStatisticsDTO.builder()
                .totalUsers(userRepository.count())
                .adminCount(userRepository.countByRole_RoleName("ROLE_ADMIN"))
                .officerCount(userRepository.countByRole_RoleName("ROLE_EXAM_OFFICER"))
                .teacherCount(userRepository.countByRole_RoleName("ROLE_TEACHER"))
                .studentCount(userRepository.countByRole_RoleName("ROLE_STUDENT"))
                .lockedCount(userRepository.countByIsLockedTrue())
                .build();
    }

    public UserDTO getUserById(Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        return mapToDTO(user);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO createUser(CreateUserDTO dto) {
        PasswordInputPolicy.requireWithinBcryptLimit(dto.getPassword());
        lockIdentifierNamespace();
        String username = dto.getUsername().trim();
        String email = dto.getEmail().trim();
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException("Username '" + username + "' đã tồn tại trong hệ thống");
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được sử dụng");
        }
        rejectOtherLoginCandidate(username, null);
        rejectOtherLoginCandidate(email, null);

        String targetRole = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
        Role role = roleRepository.findByRoleName(targetRole)
                .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(dto.getPassword()))
                .fullName(dto.getFullName().trim())
                .email(email)
                .role(role)
                .isLocked(false)
                .failedAttempts(0)
                .build();

        User saved = userRepository.save(user);
        log.info("Tạo mới thành công người dùng: {} với vai trò {}", saved.getUsername(), targetRole);
        return mapToDTO(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO updateUser(Long id, UpdateUserDTO dto) {
        lockIdentifierNamespace();
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        String email = dto.getEmail().trim();
        if (!user.getEmail().equalsIgnoreCase(email) && userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được tài khoản khác sử dụng");
        }
        // Do not block unrelated edits to legacy records; an actual email change must be unambiguous.
        if (!Objects.equals(user.getEmail(), email)) {
            rejectOtherLoginCandidate(email, id);
        }

        user.setFullName(dto.getFullName().trim());
        user.setEmail(email);

        boolean revokeSessions = false;
        if (StringUtils.hasText(dto.getRoleName())) {
            String roleName = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
            Role role = roleRepository.findByRoleName(roleName)
                    .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));
            revokeSessions = user.getRole() == null || !Objects.equals(user.getRole().getRoleName(), role.getRoleName());
            user.setRole(role);
        }

        if (dto.getIsLocked() != null) {
            revokeSessions |= dto.getIsLocked() || user.isLocked() != dto.getIsLocked();
            user.setLocked(dto.getIsLocked());
            user.setLockedUntil(null);
            if (!dto.getIsLocked()) {
                user.setFailedAttempts(0);
            }
        }

        User updated = userRepository.save(user);
        if (revokeSessions) {
            authSessions.revokeForUser(id);
        }
        return mapToDTO(updated);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        if (!StringUtils.hasText(newPassword) || newPassword.length() < 6) {
            throw new BusinessException(400, "Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        PasswordInputPolicy.requireWithinBcryptLimit(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedAttempts(0);
        user.setLocked(false);
        user.setLockedUntil(null);

        userRepository.save(user);
        authSessions.revokeForUser(id);
        log.info("Đã reset mật khẩu thành công cho tài khoản ID: {}", id);
    }

    @Transactional
    public void lockOrUnlockUser(Long id, boolean isLocked) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        user.setLocked(isLocked);
        user.setLockedUntil(null);
        if (!isLocked) {
            user.setFailedAttempts(0);
        }
        userRepository.save(user);
        authSessions.revokeForUser(id);
    }

    /**
     * A shared DB row lock, not a JVM mutex. Acquire before user reads/write locks;
     * READ_COMMITTED observes previous account mutations after a waiter acquires it.
     * Direct/import writers remain outside this Admin API guard; authentication fails
     * closed for any legacy/external cross-field ambiguity.
     */
    private void lockIdentifierNamespace() {
        roleRepository.lockAccountIdentifierNamespace().orElseThrow(() ->
                new BusinessException(503, "Không thể xác nhận cấu hình vai trò quản trị."));
    }

    /** Apply the same case/collation-aware identifier comparison used during authentication. */
    private void rejectOtherLoginCandidate(String identifier, Long currentUserId) {
        boolean usedByAnother = userRepository.findLoginCandidates(identifier).stream()
                .anyMatch(candidate -> currentUserId == null || !Objects.equals(currentUserId, candidate.getId()));
        if (usedByAnother) {
            throw new BusinessException(409, "Tên đăng nhập hoặc email trùng với tài khoản khác.");
        }
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .role(user.getRole() != null ? user.getRole().getRoleName() : null)
                .isLocked(user.isLocked())
                .failedAttempts(user.getFailedAttempts())
                .lockedUntil(user.getLockedUntil())
                .build();
    }
}

