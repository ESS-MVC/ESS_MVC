package com.ess.modules.auth.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import com.ess.modules.auth.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class UserController {

    private final UserService userService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Page<UserDTO>>> getUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String facultyCode,
            Authentication authentication) {
        boolean hasFacultyFilter = StringUtils.hasText(facultyCode);
        if (hasFacultyFilter && authentication.getAuthorities().stream()
                .noneMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"))) {
            // Preserve existing officer read-only listing without granting this new operation.
            throw new AccessDeniedException("Lọc tài khoản theo khoa yêu cầu quyền Admin");
        }
        if (page < 0 || size < 1) {
            throw new BusinessException(400, "Tham số phân trang không hợp lệ.");
        }
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("id").descending());
        Page<UserDTO> users = hasFacultyFilter
                ? userService.getUsersInFaculty(role, keyword, facultyCode, pageRequest)
                : userService.getAllUsers(role, keyword, pageRequest);
        return ResponseEntity.ok(ApiResponse.ok(users, "Lấy danh sách người dùng thành công"));
    }

    @GetMapping("/statistics")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<UserStatisticsDTO>> getUserStatistics() {
        return ResponseEntity.ok(
                ApiResponse.ok(userService.getUserStatistics(), "Lấy thống kê người dùng thành công"));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<UserDTO>> getUserById(@PathVariable Long id) {
        UserDTO user = userService.getUserById(id);
        return ResponseEntity.ok(ApiResponse.ok(user, "Lấy thông tin người dùng thành công"));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<UserDTO>> createUser(@Valid @RequestBody CreateUserDTO dto) {
        UserDTO created = userService.createUser(dto);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(created, "Tạo mới tài khoản người dùng thành công"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<UserDTO>> updateUser(
            @PathVariable Long id,
            @Valid @RequestBody UpdateUserDTO dto) {
        UserDTO updated = userService.updateUser(id, dto);
        return ResponseEntity.ok(ApiResponse.ok(updated, "Cập nhật thông tin người dùng thành công"));
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @PathVariable Long id,
            @Valid @RequestBody ResetPasswordDTO dto) {
        userService.resetPassword(id, dto.getNewPassword());
        return ResponseEntity.ok(ApiResponse.ok(null, "Reset mật khẩu người dùng thành công"));
    }

    @PatchMapping("/{id}/lock")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> toggleLock(
            @PathVariable Long id,
            @RequestParam boolean locked) {
        userService.lockOrUnlockUser(id, locked);
        String msg = locked ? "Đã khóa tài khoản thành công" : "Đã mở khóa tài khoản thành công";
        return ResponseEntity.ok(ApiResponse.ok(null, msg));
    }
}

