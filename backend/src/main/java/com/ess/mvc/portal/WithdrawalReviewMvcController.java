package com.ess.mvc.portal;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import java.util.Arrays;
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
        model.addAttribute("requests", service.listWithdrawRequestsForReview(faculty, status, academicTerm));
        model.addAttribute("status", status);
        return "mvc/portal/review-list";
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, Authentication actor, Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        populateDetail(id, actor, model);
        return "mvc/portal/review-detail";
    }

    @GetMapping("/{id}/dialog")
    public String dialog(@PathVariable Long id, Authentication actor, Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        populateDetail(id, actor, model);
        return "mvc/portal/review-detail :: requestDetail";
    }

    private void populateDetail(Long id, Authentication actor, Model model) {
        var item = service.listWithdrawRequestsForReview(null, "ALL", null).stream()
                .filter(r -> Objects.equals(r.getId(), id))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca."));
        model.addAttribute("requestItem", item);
        boolean canReview = actor.getAuthorities().stream().anyMatch(a -> "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        model.addAttribute("canReview", canReview);
        if (canReview && "PENDING".equalsIgnoreCase(item.getStatus())) {
            model.addAttribute("replacements", service.getEligibleReplacements(id));
        }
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

    @GetMapping("/{id}/evidence/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<byte[]> previewEvidence(@PathVariable Long id, Authentication actor) {
        boolean privileged = actor.getAuthorities().stream().anyMatch(a ->
                "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_EXAM_OFFICER".equals(a.getAuthority()));
        var content = service.loadWithdrawAttachment(id, actor.getName(), privileged);
        // Determine the type from the bytes, never the uploaded filename or a stored MIME claim.
        byte[] bytes = content.bytes();
        var detectedMime = service.detectRealMimeType(bytes);
        String extension = previewExtension(detectedMime, bytes);
        if (extension == null) {
            return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                    .cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .header("Cross-Origin-Resource-Policy", "same-origin")
                .header("Content-Security-Policy", "default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("minh-chung-" + id + extension, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(detectedMime))
                .body(bytes);
    }

    /** Type allowlist plus basic end markers; the browser's isolated viewers parse the document. */
    private static String previewExtension(String mime, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        return switch (Objects.toString(mime, "")) {
            case "application/pdf" -> completePdfTail(bytes) ? ".pdf" : null;
            case "image/png" -> endsWith(bytes,
                    new byte[]{0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82}) ? ".png" : null;
            case "image/jpeg" -> endsWith(bytes, new byte[]{(byte) 0xFF, (byte) 0xD9}) ? ".jpg" : null;
            default -> null;
        };
    }

    private static boolean completePdfTail(byte[] bytes) {
        int end = bytes.length;
        while (end > 0 && (bytes[end - 1] == 0 || bytes[end - 1] == ' ' || bytes[end - 1] == '\t'
                || bytes[end - 1] == '\r' || bytes[end - 1] == '\n' || bytes[end - 1] == '\f')) {
            end--;
        }
        byte[] marker = "%%EOF".getBytes(StandardCharsets.US_ASCII);
        return end > marker.length && Arrays.equals(bytes, end - marker.length, end, marker, 0, marker.length);
    }

    private static boolean endsWith(byte[] bytes, byte[] suffix) {
        return bytes.length > suffix.length
                && Arrays.equals(bytes, bytes.length - suffix.length, bytes.length, suffix, 0, suffix.length);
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
