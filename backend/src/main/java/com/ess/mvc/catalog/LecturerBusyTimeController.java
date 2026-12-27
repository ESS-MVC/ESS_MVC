package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.service.LecturerService;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping(CatalogUi.PATH + "/lecturers")
@RequiredArgsConstructor
public class LecturerBusyTimeController {
    private final LecturerService lecturers;
    private final TeacherDutyPortalService teacherPortal;

    @Getter @Setter
    public static class BusyForm {
        @NotNull(message = "Hãy chọn ngày bận.")
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate busyDate;
        @Min(value = 1, message = "Ca thi phải từ 1 đến 4.")
        @Max(value = 4, message = "Ca thi phải từ 1 đến 4.")
        private int busySlot = 1;
        private String reason;
    }

    @InitBinder("busyForm")
    void restrict(WebDataBinder binder) { binder.setAllowedFields("busyDate", "busySlot", "reason"); }

    @GetMapping("/my-busy-times")
    @PreAuthorize("hasRole('TEACHER')")
    public String own(Authentication principal) {
        var summary = teacherPortal.getMySummary(principal.getName());
        if (summary == null || summary.getTeacherId() == null) {
            throw new AccessDeniedException("Tài khoản không có hồ sơ giảng viên tương ứng.");
        }
        return back(summary.getTeacherId());
    }

    @GetMapping("/{id}/busy-times")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER','TEACHER')")
    public String list(@PathVariable Long id, Authentication principal, Model model) {
        LecturerDTO lecturer = authorizedLecturer(id, principal);
        model.addAttribute("busyForm", new BusyForm());
        return page(id, lecturer, principal, model);
    }

    @PostMapping("/{id}/busy-times")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER','TEACHER')")
    public String register(@PathVariable Long id, @Valid @ModelAttribute("busyForm") BusyForm input, BindingResult errors,
            Authentication principal, Model model, HttpServletResponse response, RedirectAttributes flash) {
        LecturerDTO lecturer = authorizedLecturer(id, principal);
        if (!errors.hasErrors()) {
            try {
                lecturers.registerBusyTime(BusyTimeDTO.builder().teacherId(id).busyDate(input.getBusyDate())
                        .busySlot(input.getBusySlot()).reason(input.getReason()).build());
                flash.addFlashAttribute("notice", "Đã ghi nhận ca bận.");
                return back(id);
            } catch (BusinessException error) {
                response.setStatus(error.getCode());
                model.addAttribute("problem", error.getMessage());
                return page(id, lecturer, principal, model);
            }
        }
        response.setStatus(400);
        return page(id, lecturer, principal, model);
    }

    @PostMapping("/{id}/busy-times/{busyId}/delete")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER','TEACHER')")
    public String remove(@PathVariable Long id, @PathVariable Long busyId, Authentication principal, RedirectAttributes flash) {
        authorizedLecturer(id, principal);
        lecturers.deleteBusyTime(id, busyId);
        flash.addFlashAttribute("notice", "Đã hủy ca bận.");
        return back(id);
    }

    LecturerDTO authorizedLecturer(Long id, Authentication principal) {
        if (!CatalogUi.hasRole(principal, "ADMIN") && !CatalogUi.hasRole(principal, "EXAM_OFFICER")
                && !CatalogUi.hasRole(principal, "TEACHER")) throw new AccessDeniedException("Không có quyền xem ca bận.");
        LecturerDTO dto = lecturers.getLecturerById(id);
        if (!CatalogUi.hasRole(principal, "ADMIN") && !CatalogUi.hasRole(principal, "EXAM_OFFICER")
                && (dto.getTeacherCode() == null || !dto.getTeacherCode().equalsIgnoreCase(principal.getName()))) {
            throw new AccessDeniedException("Chỉ được thao tác ca bận của chính mình.");
        }
        return dto;
    }

    private String page(Long id, LecturerDTO lecturer, Authentication principal, Model model) {
        model.addAttribute("lecturer", lecturer);
        model.addAttribute("busyRows", lecturers.getBusyTimes(id));
        model.addAttribute("slots", List.of(1, 2, 3, 4));
        model.addAttribute("canManageBusy", CatalogUi.hasRole(principal, "EXAM_OFFICER")
                || CatalogUi.hasRole(principal, "TEACHER"));
        return CatalogUi.VIEW + "busy-times";
    }

    private String back(Long id) { return "redirect:" + CatalogUi.PATH + "/lecturers/" + id + "/busy-times"; }
}
