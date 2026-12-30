package com.ess.mvc;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.auth.service.LoginIpThrottledException;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

@Controller
@RequestMapping("/mvc")
@RequiredArgsConstructor
public class MvcAuthController {
    private final AuthService auth;
    private final com.ess.modules.auth.service.UserService userService;
    private final HttpSessionCsrfTokenRepository mvcCsrfTokens;
    private static final String INVALID_CREDENTIALS = "Tên đăng nhập hoặc mật khẩu không chính xác.";

    @GetMapping({"", "/"})
    public String home(Authentication principal) { return landing(principal); }

    @GetMapping("/login")
    public String login(Model model, Authentication principal) {
        if (signedIn(principal)) return landing(principal);
        model.addAttribute("form", new LoginDTO());
        return "mvc/login";
    }

    @PostMapping("/login")
    public String authenticate(@Valid @ModelAttribute("form") LoginDTO form, BindingResult errors,
            HttpServletRequest req, HttpServletResponse res, Model model, Authentication principal) {
        if (signedIn(principal)) return landing(principal);
        if (errors.hasErrors()) {
            form.setPassword(null);
            res.setStatus(400);
            model.addAttribute("error", "Vui lòng nhập đầy đủ tài khoản và mật khẩu.");
            return "mvc/login";
        }
        try {
            HttpSession session = req.getSession(true);
            synchronized (WebUtils.getSessionMutex(session)) {
                if (session.getAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE) instanceof TokenDTO) {
                    // A concurrent sign-in won; reconstruct its durable principal before deciding the landing.
                    return "redirect:/mvc/";
                }
                TokenDTO tokens = auth.authenticateUser(form, req.getRemoteAddr());
                if (!AuthSessionService.isSupportedRole(tokens.getRole())) {
                    // The issuer rejects unsupported roles before persistence. Defend this boundary
                    // as well: never install an unexpected token pair, and revoke it if returned.
                    auth.logout("Bearer " + tokens.getAccessToken(), tokens.getRefreshToken());
                    throw new BadCredentialsException(INVALID_CREDENTIALS);
                }
                String destination = landingForRole(tokens.getRole());
                req.changeSessionId();
                mvcCsrfTokens.saveToken(null, req, res);
                session.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE, tokens);
                return destination;
            }
        } catch (LoginIpThrottledException e) {
            res.setStatus(429);
            res.setHeader("Retry-After", Long.toString(e.getRetryAfterSeconds()));
            model.addAttribute("error", "Quá nhiều lần đăng nhập. Vui lòng thử lại sau.");
            model.addAttribute("retryAfterSeconds", Math.max(0L, e.getRetryAfterSeconds()));
        } catch (AuthenticationException e) {
            // A lock is still enforced internally. Never disclose account existence/lock state via
            // HTTP status, translated exception text, headers, or the account-specific countdown.
            res.setStatus(401);
            model.addAttribute("error", INVALID_CREDENTIALS);
        } catch (BusinessException e) {
            res.setStatus(e.getCode());
            model.addAttribute("error", e.getCode() >= 500 ? "Hệ thống tạm thời chưa sẵn sàng." : "Không thể đăng nhập.");
        } finally { form.setPassword(null); }
        return "mvc/login";
    }

    @PostMapping("/logout")
    public String logout(HttpServletRequest req, HttpServletResponse res) {
        HttpSession session = req.getSession(false);
        if (session != null) {
            synchronized (WebUtils.getSessionMutex(session)) {
                if (session.getAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE) instanceof TokenDTO tokens) {
                    auth.logout("Bearer " + tokens.getAccessToken(), tokens.getRefreshToken());
                }
                session.invalidate();
            }
        }
        SecurityContextHolder.clearContext();
        return "redirect:/mvc/login?logout";
    }

    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER', 'TEACHER', 'STUDENT')")
    public String dashboard(Authentication principal, Model model) {
        model.addAttribute("username", principal.getName());
        var roles = principal.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        model.addAttribute("roles", roles);
        boolean admin = roles.contains("ROLE_ADMIN");
        boolean staff = admin || roles.contains("ROLE_EXAM_OFFICER");
        model.addAttribute("admin", admin);
        model.addAttribute("staff", staff);
        model.addAttribute("teacher", roles.contains("ROLE_TEACHER"));
        model.addAttribute("student", roles.contains("ROLE_STUDENT"));
        if (staff) model.addAttribute("userStats", userService.getUserStatistics());
        return "mvc/dashboard";
    }

    private String landing(Authentication principal) {
        if (!signedIn(principal)) return "redirect:/mvc/login";
        return principal.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .filter(role -> "ROLE_ADMIN".equals(role) || "ROLE_EXAM_OFFICER".equals(role))
                .findFirst().map(MvcAuthController::landingForRole)
                .orElseGet(() -> principal.getAuthorities().stream().map(a -> a.getAuthority())
                        .filter(role -> "ROLE_TEACHER".equals(role) || "ROLE_STUDENT".equals(role))
                        .findFirst().map(MvcAuthController::landingForRole)
                        .orElseThrow(() -> new AccessDeniedException("Không có quyền truy cập.")));
    }

    private static String landingForRole(String role) {
        role = AuthSessionService.canonicalRole(role);
        if ("ROLE_TEACHER".equals(role)) return "redirect:/mvc/teacher";
        if ("ROLE_STUDENT".equals(role)) return "redirect:/mvc/student";
        if ("ROLE_ADMIN".equals(role) || "ROLE_EXAM_OFFICER".equals(role)) return "redirect:/mvc/dashboard";
        throw new AccessDeniedException("Không có quyền truy cập.");
    }

    private boolean signedIn(Authentication principal) {
        return principal != null && principal.isAuthenticated() && !(principal instanceof AnonymousAuthenticationToken);
    }
}
