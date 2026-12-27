package com.ess.mvc.people;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.lecturer.service.FacultyService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/mvc/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AccountManagementMvcController {
    private final UserService users;
    private final FacultyService faculties;

    @ModelAttribute("roles")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public java.util.Map<String, String> roles() { return PeopleViews.ROLES; }

    @InitBinder("createForm")
    void bindCreate(WebDataBinder binder) {
        binder.setAllowedFields("username", "password", "fullName", "email", "roleName");
        trimField(binder, "username");
        trimField(binder, "fullName");
        trimField(binder, "email");
    }

    @InitBinder("editForm")
    void bindProfile(WebDataBinder binder) {
        binder.setAllowedFields("fullName", "email", "roleName");
        trimField(binder, "fullName");
        trimField(binder, "email");
    }

    // React validates trimmed nonsecret inputs; never trim/normalize a password.
    private static void trimField(WebDataBinder binder, String name) {
        binder.registerCustomEditor(String.class, name, new StringTrimmerEditor(true));
    }

    public record LedgerQuery(int page, int size, String role, String keyword, String facultyCode) {}
    @ModelAttribute("ledger")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public LedgerQuery ledger(HttpServletRequest request, Authentication principal) {
        return new LedgerQuery(navNumber(request.getParameter("page"), 0, 0),
                navNumber(request.getParameter("size"), 10, 1),
                request.getParameter("role"), request.getParameter("keyword"),
                PeopleViews.hasRole(principal, "ROLE_ADMIN") ? request.getParameter("facultyCode") : null);
    }
    private static int navNumber(String value, int fallback, int minimum) {
        try { int result = Integer.parseInt(value); return result < minimum ? fallback : result; }
        catch (NumberFormatException e) { return fallback; }
    }

    private static void preserveLedger(Model model, RedirectAttributes redirect) {
        if (!(model.getAttribute("ledger") instanceof LedgerQuery q)) return;
        redirect.addAttribute("page", q.page());
        redirect.addAttribute("size", q.size());
        if (StringUtils.hasText(q.role())) redirect.addAttribute("role", q.role());
        if (StringUtils.hasText(q.keyword())) redirect.addAttribute("keyword", q.keyword());
        if (StringUtils.hasText(q.facultyCode())) redirect.addAttribute("facultyCode", q.facultyCode());
    }

    static String lockStatus(UserDTO user, LocalDateTime now) {
        if (!user.isLocked()) return "Hoạt động";
        if (user.getLockedUntil() == null) return "Khóa vĩnh viễn";
        return now.isBefore(user.getLockedUntil())
                ? "Khóa tạm thời" : "Hết thời hạn khóa tạm (mở khi đăng nhập)";
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public String index(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size, @RequestParam(required = false) String role,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String facultyCode,
            Authentication principal, Model model) {
        boolean admin = PeopleViews.hasRole(principal, "ROLE_ADMIN");
        boolean hasFaculty = StringUtils.hasText(facultyCode);
        if (hasFaculty && !admin) throw new AccessDeniedException("Lọc tài khoản theo khoa yêu cầu quyền Admin");
        PeopleViews.requirePage(page, size);
        var pageable = PageRequest.of(page, size, Sort.by("id").descending());
        var result = hasFaculty ? users.getUsersInFaculty(role, keyword, facultyCode, pageable)
                : users.getAllUsers(role, keyword, pageable);
        model.addAttribute("users", result);
        Map<Long, String> statusById = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now();
        result.getContent().forEach(u -> statusById.put(u.getId(), lockStatus(u, now)));
        model.addAttribute("statusById", statusById);
        model.addAttribute("stats", users.getUserStatistics());
        model.addAttribute("admin", admin);
        if (admin) model.addAttribute("faculties", faculties.getFaculties());
        model.addAttribute("roleFilter", role);
        model.addAttribute("keyword", keyword);
        model.addAttribute("facultyCode", facultyCode);
        model.addAttribute("size", size);
        return "mvc/people/users";
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public String details(@PathVariable Long id, Authentication principal, Model model) {
        UserDTO user = users.getUserById(id);
        model.addAttribute("user", user);
        model.addAttribute("lockStatus", lockStatus(user, LocalDateTime.now()));
        model.addAttribute("admin", PeopleViews.hasRole(principal, "ROLE_ADMIN"));
        return "mvc/people/user-detail";
    }

    @GetMapping("/new")
    public String createForm(Model model) {
        model.addAttribute("createForm", new CreateUserDTO());
        return "mvc/people/user-create";
    }

    @PostMapping
    public String create(@Valid @ModelAttribute("createForm") CreateUserDTO form, BindingResult binding,
            HttpServletResponse response, Model model, RedirectAttributes redirect) {
        try {
            if (binding.hasErrors()) {
                PeopleViews.validationErrors(model, response, binding);
                return "mvc/people/user-create";
            }
            UserDTO created = users.createUser(form);
            redirect.addFlashAttribute("success", "Đã tạo tài khoản.");
            preserveLedger(model, redirect);
            return "redirect:/mvc/users/" + created.getId();
        } catch (BusinessException e) {
            PeopleViews.businessError(model, response, e);
            return "mvc/people/user-create";
        } finally { form.setPassword(null); }
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        UserDTO user = users.getUserById(id);
        model.addAttribute("user", user);
        model.addAttribute("editForm", UpdateUserDTO.builder().fullName(user.getFullName())
                .email(user.getEmail()).roleName(user.getRole()).build());
        return "mvc/people/user-edit";
    }

    @PostMapping("/{id}/edit")
    public String edit(@PathVariable Long id, @Valid @ModelAttribute("editForm") UpdateUserDTO form,
            BindingResult binding, HttpServletResponse response, Model model, RedirectAttributes redirect) {
        if (binding.hasErrors()) PeopleViews.validationErrors(model, response, binding);
        else {
            try {
                users.updateUser(id, form);
                redirect.addFlashAttribute("success", "Đã cập nhật thông tin tài khoản.");
                preserveLedger(model, redirect);
                return "redirect:/mvc/users/" + id;
            } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
        }
        model.addAttribute("user", users.getUserById(id));
        return "mvc/people/user-edit";
    }

    @PostMapping("/{id}/lock")
    public String lock(@PathVariable Long id, @RequestParam boolean locked, Model model, RedirectAttributes redirect) {
        users.lockOrUnlockUser(id, locked);
        redirect.addFlashAttribute("success", locked ? "Đã khóa tài khoản." : "Đã mở khóa tài khoản.");
        preserveLedger(model, redirect);
        return "redirect:/mvc/users/" + id;
    }

    @GetMapping("/{id}/reset-password")
    public String resetForm(@PathVariable Long id, Model model) {
        model.addAttribute("user", users.getUserById(id));
        return "mvc/people/user-reset";
    }

    @PostMapping("/{id}/reset-password")
    public String reset(@PathVariable Long id, @Valid @ModelAttribute("resetForm") ResetPasswordDTO form,
            BindingResult binding, HttpServletResponse response, Model model, RedirectAttributes redirect) {
        try {
            if (binding.hasErrors()) PeopleViews.validationErrors(model, response, binding);
            else {
                try {
                    users.resetPassword(id, form.getNewPassword());
                    redirect.addFlashAttribute("success", "Đã đặt lại mật khẩu và thu hồi các phiên cũ.");
                    preserveLedger(model, redirect);
                    return "redirect:/mvc/users/" + id;
                } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
            }
            return resetForm(id, model);
        } finally { form.setNewPassword(null); }
    }
}
