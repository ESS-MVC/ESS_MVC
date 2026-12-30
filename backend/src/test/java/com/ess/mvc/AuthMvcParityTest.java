package com.ess.mvc;

import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.LoginIpThrottledException;
import com.ess.modules.auth.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthMvcParityTest {
    @Test void temporaryLockUsesGenericInvalidCredentialsAndDoesNotIssueSession() {
        assertGenericFailure(new LockedException(
                "Tài khoản đang bị tạm khóa. Vui lòng thử lại sau 7 phút."));
    }

    @Test void permanentLockAndUnknownOrWrongPasswordShareIdenticalPublicDenial() {
        assertGenericFailure(new LockedException("Tài khoản đã bị quản trị viên khóa vĩnh viễn."));
        assertGenericFailure(new LockedException("999 phút"));
        assertGenericFailure(new BadCredentialsException("account not found"));
        assertGenericFailure(new BadCredentialsException("incorrect password"));
    }

    private static void assertGenericFailure(AuthenticationException failure) {
        AuthService auth = mock(AuthService.class);
        when(auth.authenticateUser(any(), anyString())).thenThrow(failure);
        var form = new LoginDTO();
        form.setUsername("demo"); form.setPassword("demo-test-secret");
        var request = new MockHttpServletRequest(); request.setRemoteAddr("127.0.0.1");
        var response = new MockHttpServletResponse(); var model = new ExtendedModelMap();
        var controller = new MvcAuthController(auth, mock(UserService.class), new HttpSessionCsrfTokenRepository());
        assertEquals("mvc/login", controller.authenticate(form, new BeanPropertyBindingResult(form, "form"),
                request, response, model, null));
        assertEquals(401, response.getStatus());
        assertEquals("Tên đăng nhập hoặc mật khẩu không chính xác.", model.get("error"));
        assertNull(model.get("retryAfterSeconds"));
        assertNull(response.getHeader("Retry-After"));
        assertNull(response.getHeader("Location"));
        assertNull(request.getSession(false).getAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE));
        assertNull(form.getPassword());
    }

    @Test void ipThrottlePreservesActualRetryAfterHeaderAndUiValue() {
        AuthService auth = mock(AuthService.class);
        var failure = new LoginIpThrottledException(37L);
        when(auth.authenticateUser(any(), anyString())).thenThrow(failure);
        var form = new LoginDTO(); form.setUsername("demo"); form.setPassword("secret");
        var request = new MockHttpServletRequest(); request.setRemoteAddr("127.0.0.1");
        var response = new MockHttpServletResponse(); var model = new ExtendedModelMap();
        var controller = new MvcAuthController(auth, mock(UserService.class), new HttpSessionCsrfTokenRepository());
        assertEquals("mvc/login",controller.authenticate(form,new BeanPropertyBindingResult(form,"form"),request,response,model,null));
        assertEquals(429,response.getStatus());
        assertEquals("37",response.getHeader("Retry-After")); assertEquals(37L,model.get("retryAfterSeconds"));
        assertNull(form.getPassword());
    }
}
