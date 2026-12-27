package com.ess.modules.auth.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.auth.dto.ChangeOwnPasswordDTO;
import com.ess.modules.auth.service.AccountPasswordService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/account")
@RequiredArgsConstructor
public class AccountPasswordController {
    private final AccountPasswordService passwords;

    @PostMapping("/password")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Void>> changeOwnPassword(
            Authentication authentication,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody ChangeOwnPasswordDTO request) {
        if (authentication == null || !authorization.startsWith("Bearer ")) {
            throw new BadCredentialsException("Invalid session");
        }
        passwords.changeOwnPassword(authentication.getName(), authorization.substring(7).trim(), request);
        return ResponseEntity.ok(ApiResponse.ok(null, "Đã đổi mật khẩu. Vui lòng đăng nhập lại."));
    }
}
