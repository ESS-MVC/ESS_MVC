package com.ess.mvc.portal;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

@Controller
@RequestMapping("/mvc/withdrawals")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class WithdrawalReviewMvcController {
    private final InvigilatorDutyService service;

    @GetMapping({"", "/"})
    public String list(@RequestParam(required = false) String faculty,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String academicTerm,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("requests", service.listWithdrawRequests(faculty, status, academicTerm));
        model.addAttribute("status", status);
        return "mvc/portal/review-list";
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, Authentication actor, Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        var item = service.listWithdrawRequests(null, "ALL", null).stream()
                .filter(r -> Objects.equals(r.getId(), id))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca."));
        model.addAttribute("requestItem", item);
        boolean canReview = actor.getAuthorities().stream().anyMatch(a -> "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        model.addAttribute("canReview", canReview);
        if (canReview && "PENDING".equalsIgnoreCase(item.getStatus())) {
            model.addAttribute("replacements", service.getEligibleReplacements(id));
        }
        return "mvc/portal/review-detail";
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String approve(@PathVariable Long id, @RequestParam Long replacementInvigilatorId,
            Authentication actor, RedirectAttributes flash) {
        service.approveWithdrawRequest(id, replacementInvigilatorId, actor.getName());
        flash.addFlashAttribute("success", "Đã duyệt đơn và phân công giám thị thay thế.");
        return "redirect:/mvc/withdrawals";
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String reject(@PathVariable Long id, @RequestParam String reason,
            Authentication actor, RedirectAttributes flash) {
        service.rejectWithdrawRequest(id, reason, actor.getName());
        flash.addFlashAttribute("success", "Đã từ chối đơn xin rút ca.");
        return "redirect:/mvc/withdrawals";
    }

    @GetMapping("/{id}/evidence")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<byte[]> evidence(@PathVariable Long id, Authentication actor) {
        boolean privileged = actor.getAuthorities().stream().anyMatch(a ->
                "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        var content = service.loadWithdrawAttachment(id, actor.getName(), privileged);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(content.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(content.mimeType()))
                .body(content.bytes());
    }

    @PostMapping(value = "/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('EXAM_OFFICER', 'TEACHER')")
    public String uploadDraftEvidence(@PathVariable Long id, @RequestPart("file") MultipartFile file,
            Authentication actor, RedirectAttributes flash) throws IOException {
        boolean privileged = actor.getAuthorities().stream().anyMatch(a ->
                "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        service.uploadWithdrawAttachment(id,
                file != null ? file.getOriginalFilename() : null,
                file != null ? file.getBytes() : null,
                actor.getName(),
                privileged);
        flash.addFlashAttribute("success", "Đã cập nhật tệp minh chứng.");
        boolean officer = actor.getAuthorities().stream().anyMatch(a -> "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        return officer ? "redirect:/mvc/withdrawals/" + id : "redirect:/mvc/teacher/withdrawals";
    }
}
