package com.ess.modules.auth.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.RefreshTokenDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.LoginIpThrottledException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /**
     * Đăng nhập người dùng và cấp cặp JWT Access Token / Refresh Token.
     */
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<TokenDTO>> login(@Valid @RequestBody LoginDTO req, HttpServletRequest request) {
        TokenDTO tokenDTO = authService.authenticateUser(req, request.getRemoteAddr());
        return ResponseEntity.ok(ApiResponse.ok(tokenDTO, "Đăng nhập thành công"));
    }

    @ExceptionHandler(LoginIpThrottledException.class)
    public ResponseEntity<ApiResponse<Void>> ipRateLimited(LoginIpThrottledException error) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(error.getRetryAfterSeconds()))
                .body(ApiResponse.error(error.getMessage(), null));
    }

    /**
     * Làm mới token khi Access Token hết hạn (60 phút).
     */
    @PostMapping("/refresh-token")
    public ResponseEntity<ApiResponse<TokenDTO>> refreshToken(@Valid @RequestBody RefreshTokenDTO payload) {
        TokenDTO tokenDTO = authService.refreshAccessToken(payload.getRefreshToken());
        return ResponseEntity.ok(ApiResponse.ok(tokenDTO, "Cấp mới Access Token thành công"));
    }

    /**
     * Đăng xuất an toàn và thu hồi Token (Jira ESS-68 Acceptance Criteria 4).
     * Thu hồi cả Access Token (qua Header Authorization) và Refresh Token (qua Body tùy chọn).
     */
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @RequestHeader(value = "Authorization", required = false) String token,
            @RequestBody(required = false) RefreshTokenDTO payload) {
        String refreshToken = payload != null ? payload.getRefreshToken() : null;
        authService.logout(token, refreshToken);
        return ResponseEntity.ok(ApiResponse.ok(null, "Đăng xuất thành công"));
    }
}
