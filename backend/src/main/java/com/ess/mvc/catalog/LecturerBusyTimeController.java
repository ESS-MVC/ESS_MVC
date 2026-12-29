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
import jakarta.validation.constraints.Size;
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
        // Legacy scalar field remains supported; new forms send only repeated busySlots.
        private Integer busySlot;
        @Size(max = 4, message = "Chỉ được chọn tối đa 4 ca bận.")
        private List<@NotNull @Min(1) @Max(4) Integer> busySlots = List.of();
        @Size(max = 255, message = "Lý do ca bận không được vượt quá 255 ký tự.")
        private String reason;

        @NotNull(message = "Hãy chọn ca bận.")
        @Min(value = 1, message = "Ca thi phải từ 1 đến 4.")
        @Max(value = 4, message = "Ca thi phải từ 1 đến 4.")
        public Integer getBusySlot() {
            return hasSlotSelection() ? busySlots.getFirst() : busySlot;
        }

        boolean hasSlotSelection() {
            return busySlots != null && !busySlots.isEmpty();
        }

        boolean hasConflictingSlotFields() {
            return busySlot != null && hasSlotSelection();
        }
    }

    @InitBinder("busyForm")
    void restrict(WebDataBinder binder) { binder.setAllowedFields("busyDate", "busySlot", "busySlots", "reason"); }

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
        BusyForm form = new BusyForm();
        form.setBusySlots(List.of(1));
        model.addAttribute("busyForm", form);
        return page(id, lecturer, principal, model);
    }

    @PostMapping("/{id}/busy-times")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER','TEACHER')")
    public String register(@PathVariable Long id, @Valid @ModelAttribute("busyForm") BusyForm input, BindingResult errors,
            Authentication principal, Model model, HttpServletResponse response, RedirectAttributes flash) {
        LecturerDTO lecturer = authorizedLecturer(id, principal);
        if (input.hasConflictingSlotFields()) {
            errors.rejectValue("busySlot", "busySlot.conflicting", "Chỉ gửi một kiểu chọn ca bận.");
        }
        if (!errors.hasErrors()) {
            try {
                if (input.hasSlotSelection() && input.getBusySlots().size() > 1) {
                    lecturers.registerBusyTimes(id, input.getBusyDate(), input.getBusySlots(), input.getReason());
                } else {
                    lecturers.registerBusyTime(BusyTimeDTO.builder().teacherId(id).busyDate(input.getBusyDate())
                            .busySlot(input.getBusySlot()).reason(input.getReason()).build());
                }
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
