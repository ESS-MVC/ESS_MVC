package com.ess.mvc.people;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.ChangeOwnPasswordDTO;
import com.ess.modules.auth.service.AccountPasswordService;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import java.util.Objects;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.WebUtils;

@Controller
@RequestMapping("/mvc/account/password")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class OwnPasswordMvcController {
    private final AccountPasswordService passwords;

    @GetMapping
    public String form() { return "mvc/people/own-password"; }

    @PostMapping
    public String change(@Valid @ModelAttribute("passwordForm") ChangeOwnPasswordDTO form,
            BindingResult binding, @RequestParam(required = false) String confirmation,
            Authentication principal, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        try {
            if (binding.hasErrors()) {
                PeopleViews.validationErrors(model, response, binding);
                return "mvc/people/own-password";
            }
            if (confirmation == null || !Objects.equals(form.getNewPassword(), confirmation)) {
                response.setStatus(400);
                model.addAttribute("error", "Mật khẩu xác nhận không khớp.");
                return "mvc/people/own-password";
            }
            HttpSession session = request.getSession(false);
            if (session == null || principal == null) return "redirect:/mvc/login";
            synchronized (WebUtils.getSessionMutex(session)) {
                var token = MvcSessionAuthenticationFilter.currentAccessToken(session);
                if (token.isEmpty()) return "redirect:/mvc/login";
                passwords.changeOwnPassword(principal.getName(), token.get(), form);
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
            return "redirect:/mvc/login?passwordChanged";
        } catch (BadCredentialsException e) {
            response.setStatus(401);
            model.addAttribute("error", "Mật khẩu hiện tại không đúng hoặc phiên đăng nhập đã hết hạn.");
        } catch (BusinessException e) {
            PeopleViews.businessError(model, response, e);
        } finally {
            form.setCurrentPassword(null);
            form.setNewPassword(null);
        }
        return "mvc/people/own-password";
    }
}
