package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.ChangeOwnPasswordDTO;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountPasswordService {
    private final UserRepository users;
    private final AuthSessionService sessions;
    private final PasswordEncoder passwords;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void changeOwnPassword(String username, String accessToken, ChangeOwnPasswordDTO request) {
        User user = users.findByUsernameForUpdate(username)
                .filter(account -> username.equals(account.getUsername()))
                .orElseThrow(AccountPasswordService::denied);
        if (user.isLocked() || sessions.authenticateAccess(accessToken)
                .filter(principal -> username.equals(principal.username()))
                .isEmpty()) {
            throw denied();
        }

        if (!PasswordInputPolicy.isWithinBcryptLimit(request.getCurrentPassword())
                || !passwords.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw denied();
        }
        PasswordInputPolicy.requireWithinBcryptLimit(request.getNewPassword());
        String replacement;
        try {
            replacement = passwords.encode(request.getNewPassword());
        } catch (IllegalArgumentException unsupportedPassword) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "Mật khẩu mới không hợp lệ.");
        }
        user.setPasswordHash(replacement);
        users.save(user);
        sessions.revokeForUser(user.getId());
    }

    private static BadCredentialsException denied() {
        return new BadCredentialsException("Invalid credentials or inactive session");
    }
}
