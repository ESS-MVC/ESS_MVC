package com.ess.mvc.people;

import com.ess.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

final class PeopleViews {
    private PeopleViews() {}

    static final Map<String, String> ROLES;
    static {
        Map<String, String> roles = new LinkedHashMap<>();
        roles.put("ROLE_ADMIN", "Quản trị viên");
        roles.put("ROLE_EXAM_OFFICER", "Cán bộ khảo thí");
        roles.put("ROLE_TEACHER", "Giảng viên");
        roles.put("ROLE_STUDENT", "Sinh viên");
        ROLES = Collections.unmodifiableMap(roles);
    }

    static boolean hasRole(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> authority.equals(a.getAuthority()));
    }

    static void requirePage(int page, int size) {
        if (page < 0 || size < 1) throw new BusinessException("Tham số phân trang không hợp lệ.");
    }

    static void validationErrors(Model model, HttpServletResponse response, BindingResult binding) {
        response.setStatus(400);
        // Never include rejected values; some forms contain credentials.
        model.addAttribute("fieldErrors", binding.getFieldErrors().stream()
                .map(error -> "typeMismatch".equals(error.getCode())
                        ? "Trường " + error.getField() + " không đúng định dạng."
                        : error.getDefaultMessage())
                .distinct().toList());
    }

    static void businessError(Model model, HttpServletResponse response, BusinessException e) {
        response.setStatus(e.getCode());
        model.addAttribute("error", message(e));
    }

    static String message(BusinessException e) {
        return e.getCode() >= 500 ? "Hệ thống tạm thời chưa sẵn sàng." : e.getMessage();
    }
}
