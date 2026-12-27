package com.ess.mvc;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.LoginDTO;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.LoginIpThrottledException;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;
import java.util.regex.Pattern;

@Controller
@RequestMapping("/mvc")
@RequiredArgsConstructor
public class MvcAuthController {
    private final AuthService auth;
    private final com.ess.modules.auth.service.UserService userService;
    private final HttpSessionCsrfTokenRepository mvcCsrfTokens;
    // Existing AuthService reports temporary lock minutes using a ceiling, max 15 minutes.
    private static final Pattern TEMPORARY_WAIT = Pattern.compile("(\\d+)\\s*phút", Pattern.CASE_INSENSITIVE);
    static long temporaryWaitSeconds(String message) {
        if (message == null) return 0L;
        var match = TEMPORARY_WAIT.matcher(message);
        if (!match.find()) return 0L;
        try { return Math.min(15L, Math.max(0L, Long.parseLong(match.group(1)))) * 60L; }
        catch (NumberFormatException invalid) { return 0L; }
    }

    @GetMapping({"", "/"})
    public String home() { return "redirect:/mvc/dashboard"; }

    @GetMapping("/login")
    public String login(Model model, Authentication principal) {
        if (signedIn(principal)) return "redirect:/mvc/dashboard";
        model.addAttribute("form", new LoginDTO());
        return "mvc/login";
    }

    @PostMapping("/login")
    public String authenticate(@Valid @ModelAttribute("form") LoginDTO form, BindingResult errors,
            HttpServletRequest req, HttpServletResponse res, Model model, Authentication principal) {
        if (signedIn(principal)) return "redirect:/mvc/dashboard";
        if (errors.hasErrors()) {
            form.setPassword(null);
            res.setStatus(400);
            model.addAttribute("error", "Vui lòng nhập đầy đủ tài khoản và mật khẩu.");
            return "mvc/login";
        }
        try {
            HttpSession session = req.getSession(true);
            synchronized (WebUtils.getSessionMutex(session)) {
                if (session.getAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE) instanceof TokenDTO existing) {
                    return "redirect:/mvc/dashboard";
                }
                TokenDTO tokens = auth.authenticateUser(form, req.getRemoteAddr());
                req.changeSessionId();
                mvcCsrfTokens.saveToken(null, req, res);
                session.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE, tokens);
            }
            return "redirect:/mvc/dashboard";
        } catch (LoginIpThrottledException e) {
            res.setStatus(429);
            res.setHeader("Retry-After", Long.toString(e.getRetryAfterSeconds()));
            model.addAttribute("error", "Quá nhiều lần đăng nhập. Vui lòng thử lại sau.");
            model.addAttribute("retryAfterSeconds", Math.max(0L, e.getRetryAfterSeconds()));
        } catch (LockedException e) {
            res.setStatus(423);
            model.addAttribute("error", e.getMessage());
            model.addAttribute("retryAfterSeconds", temporaryWaitSeconds(e.getMessage()));
        } catch (AuthenticationException e) {
            res.setStatus(401);
            model.addAttribute("error", "Tên đăng nhập hoặc mật khẩu không chính xác.");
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

    private boolean signedIn(Authentication principal) {
        return principal != null && principal.isAuthenticated() && !(principal instanceof AnonymousAuthenticationToken);
    }
}
