package com.ess.mvc.portal;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.service.TeacherDutyExportPortalService;
import com.ess.modules.lecturer.service.TeacherDutyFilter;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import com.ess.modules.lecturer.service.TeacherWithdrawalPortalService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Objects;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mvc/teacher")
@PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
public class TeacherPortalMvcController {
    private final TeacherDutyPortalService duty;
    private final TeacherWithdrawalPortalService requests;
    private final TeacherDutyExportPortalService exports;

    @GetMapping({"", "/"})
    public String duties(Authentication actor, @ModelAttribute("filters") DutyFilters filters,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        String teacherCode = actor.getName();
        model.addAttribute("summary", duty.getMySummary(teacherCode));
        model.addAttribute("duties", duty.getMyDuties(teacherCode, filters.toFilter()));
        return "mvc/portal/teacher-duties";
    }

    @GetMapping("/export.{format:xlsx|pdf|ics}")
    public ResponseEntity<byte[]> export(Authentication actor, @PathVariable String format,
            @ModelAttribute("filters") DutyFilters filters) {
        String code = actor.getName();
        TeacherDutyFilter filter = filters.toFilter();
        byte[] bytes = switch (format) {
            case "xlsx" -> exports.exportMyDutiesExcel(code, filter);
            case "pdf" -> exports.exportMyDutiesPdf(code, filter);
            case "ics" -> exports.exportMyDutiesIcs(code, filter);
            default -> throw new ResourceNotFoundException("Định dạng xuất lịch coi thi không tồn tại.");
        };
        String contentType = switch (format) {
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pdf" -> MediaType.APPLICATION_PDF_VALUE;
            case "ics" -> "text/calendar; charset=UTF-8";
            default -> throw new ResourceNotFoundException("Định dạng xuất lịch coi thi không tồn tại.");
        };
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(contentType));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("lich-coi-thi-ca-nhan-" + code + "." + format).build());
        return PortalResponses.privateFile(ResponseEntity.ok().headers(headers).body(bytes));
    }

    @GetMapping("/withdrawals")
    public String requests(Authentication actor, Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("sentRequests", requests.getMyWithdrawalRequests(actor.getName()));
        model.addAttribute("incomingRequests", requests.getIncomingSwapRequests(actor.getName()));
        return "mvc/portal/teacher-requests";
    }

    @GetMapping("/withdrawals/new")
    public String newRequest(Authentication actor, @RequestParam Long sessionId,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        String teacherCode = actor.getName();
        var assignedDuty = duty.getMyDuties(teacherCode, TeacherDutyFilter.all()).stream()
                .filter(item -> Objects.equals(item.getSessionId(), sessionId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca thi trong lịch coi thi của bạn."));
        model.addAttribute("exam", assignedDuty);
        model.addAttribute("candidates", requests.getSwapCandidates(teacherCode, sessionId));
        return "mvc/portal/withdrawal-form";
    }

    @PostMapping(value = "/withdrawals", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public String submit(Authentication actor, @RequestParam Long sessionId,
            @RequestParam String reason, @RequestParam(required = false) String suggestedReplacement,
            @RequestParam MultipartFile evidence, RedirectAttributes flash) {
        requests.submitWithdrawalRequest(actor.getName(), sessionId, reason, suggestedReplacement, evidence);
        flash.addFlashAttribute("success", "Đã gửi đơn xin rút ca coi thi.");
        return "redirect:/mvc/teacher/withdrawals";
    }

    @PostMapping("/withdrawals/{id}/cancel")
    public String cancel(Authentication actor, @PathVariable Long id, RedirectAttributes flash) {
        requests.cancelPendingWithdrawal(actor.getName(), id);
        flash.addFlashAttribute("success", "Đã hủy đơn xin rút ca.");
        return "redirect:/mvc/teacher/withdrawals";
    }

    @PostMapping("/withdrawals/{id}/confirm")
    public String confirm(Authentication actor, @PathVariable Long id, RedirectAttributes flash) {
        requests.confirmPeerSwap(actor.getName(), id);
        flash.addFlashAttribute("success", "Đã đồng ý coi thi thay. Đơn được gửi tới cán bộ khảo thí.");
        return "redirect:/mvc/teacher/withdrawals";
    }

    @PostMapping("/withdrawals/{id}/reject")
    public String reject(Authentication actor, @PathVariable Long id,
            @RequestParam(defaultValue = "") String reason, RedirectAttributes flash) {
        requests.rejectPeerSwap(actor.getName(), id, reason);
        flash.addFlashAttribute("success", "Đã từ chối yêu cầu coi thi thay.");
        return "redirect:/mvc/teacher/withdrawals";
    }

    @Getter
    @Setter
    public static class DutyFilters {
        private String range = "ALL";
        private String date;
        private String academicTerm;
        private Long examScheduleId;
        private Integer timeSlot;
        private String subjectCode;
        private String roomCode;
        private String faculty;

        TeacherDutyFilter toFilter() {
            return TeacherDutyFilter.of(range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty);
        }
    }
}
