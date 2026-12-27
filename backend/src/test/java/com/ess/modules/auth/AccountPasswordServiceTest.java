package com.ess.modules.auth;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.ChangeOwnPasswordDTO;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.auth.service.AccountPasswordService;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountPasswordServiceTest {
    private static final String CALLER = "synthetic-self";
    private static final String ACCESS = "synthetic-opaque-access";
    private final UserRepository users = mock(UserRepository.class);
    private final AuthSessionService sessions = mock(AuthSessionService.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final AccountPasswordService service = new AccountPasswordService(users, sessions, passwords);
    private final User user = User.builder().id(11L).username(CALLER).passwordHash("synthetic-old-encoding").build();
    private final ChangeOwnPasswordDTO request = new ChangeOwnPasswordDTO();

    @BeforeEach
    void setup() {
        request.setCurrentPassword("synthetic-current");
        request.setNewPassword("synthetic-replacement");
        when(users.findByUsernameForUpdate(CALLER)).thenReturn(Optional.of(user));
        when(sessions.authenticateAccess(ACCESS))
                .thenReturn(Optional.of(new AuthSessionService.ActivePrincipal(CALLER, "ROLE_STUDENT")));
        when(passwords.matches(request.getCurrentPassword(), user.getPasswordHash())).thenReturn(true);
        when(passwords.encode(request.getNewPassword())).thenReturn("synthetic-new-encoding");
    }

    @Test
    void locksAndRevalidatesBeforeUpdatingOnlyCaller() {
        service.changeOwnPassword(CALLER, ACCESS, request);
        InOrder calls = inOrder(users, sessions, passwords);
        calls.verify(users).findByUsernameForUpdate(CALLER);
        calls.verify(sessions).authenticateAccess(ACCESS);
        calls.verify(passwords).matches(request.getCurrentPassword(), "synthetic-old-encoding");
        calls.verify(passwords).encode(request.getNewPassword());
        calls.verify(users).save(user);
        calls.verify(sessions).revokeForUser(11L);
        assertEquals("synthetic-new-encoding", user.getPasswordHash());
    }

    @Test
    void rejectsWrongCurrentCredentialWithoutTouchingSessions() {
        when(passwords.matches(request.getCurrentPassword(), user.getPasswordHash())).thenReturn(false);
        assertThrows(BadCredentialsException.class, () -> service.changeOwnPassword(CALLER, ACCESS, request));
        assertEquals("synthetic-old-encoding", user.getPasswordHash());
        verify(users, never()).save(any());
        verify(sessions, never()).revokeForUser(anyLong());
    }

    @Test
    void rechecksAnAlreadyEndedOwnSessionWithoutWrites() {
        when(sessions.authenticateAccess(ACCESS)).thenReturn(Optional.empty());
        assertThrows(BadCredentialsException.class, () -> service.changeOwnPassword(CALLER, ACCESS, request));
        verifyNoInteractions(passwords);
        verify(users, never()).save(any());
        verify(sessions, never()).revokeForUser(anyLong());
    }

    @Test
    void declinesLockedCallerWithoutPasswordCheck() {
        user.setLocked(true);
        assertThrows(BadCredentialsException.class, () -> service.changeOwnPassword(CALLER, ACCESS, request));
        verifyNoInteractions(passwords, sessions);
        verify(users, never()).save(any());
    }

    @Test
    void rejectsOverlengthCurrentCredentialBeforeBcryptCheck() {
        request.setCurrentPassword("€".repeat(25));
        assertThrows(BadCredentialsException.class, () -> service.changeOwnPassword(CALLER, ACCESS, request));
        verifyNoInteractions(passwords);
        verify(users, never()).save(any());
        verify(sessions, never()).revokeForUser(anyLong());
    }

    @Test
    void rejectsOverlengthReplacementWithoutWriting() {
        request.setNewPassword("€".repeat(25));
        assertEquals(400, assertThrows(BusinessException.class,
                () -> service.changeOwnPassword(CALLER, ACCESS, request)).getCode());
        verify(passwords, never()).encode(any());
        verify(users, never()).save(any());
        verify(sessions, never()).revokeForUser(anyLong());
    }

    @Test
    void doesNotChangeAccountWhenEncoderCannotAcceptInput() {
        when(passwords.encode(request.getNewPassword())).thenThrow(IllegalArgumentException.class);
        assertThrows(BusinessException.class, () -> service.changeOwnPassword(CALLER, ACCESS, request));
        verify(users, never()).save(any());
        verify(sessions, never()).revokeForUser(anyLong());
    }
}
