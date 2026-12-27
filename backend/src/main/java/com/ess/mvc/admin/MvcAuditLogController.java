package com.ess.mvc.admin;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.service.AuditLogExportService;
import com.ess.modules.admin.service.AuditLogService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@Controller
@RequestMapping("/mvc/audit-logs")
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
@RequiredArgsConstructor
public class MvcAuditLogController {

    private static final List<AuditAction> ACTIONS = List.of(
            new AuditAction("DRAG_DROP_MOVE", "Chuyển ca thi"),
            new AuditAction("DELETE_SESSION", "Xóa ca thi"),
            new AuditAction("CREATE_SCHEDULE", "Khởi tạo xếp lịch"),
            new AuditAction("SELECT_OFFICIAL_SCHEDULE", "Chọn phương án chính thức"),
            new AuditAction("SUBMIT_APPROVAL", "Gửi phê duyệt lịch thi"),
            new AuditAction("APPROVE_SCHEDULE", "Phê duyệt lịch thi"),
            new AuditAction("PUBLISH_LOCK_SCHEDULE", "Công bố và khóa lịch thi"),
            new AuditAction("REQUEST_UNLOCK_SCHEDULE", "Yêu cầu mở khóa lịch thi"),
            new AuditAction("APPROVE_UNLOCK_SCHEDULE", "Duyệt mở khóa lịch thi"),
            new AuditAction("REJECT_UNLOCK_SCHEDULE", "Từ chối mở khóa lịch thi"),
            new AuditAction("APPROVE_WITHDRAW", "Duyệt đơn rút ca"),
            new AuditAction("REJECT_WITHDRAW", "Từ chối đơn rút ca"),
            new AuditAction("DATABASE_BACKUP", "Sao lưu cơ sở dữ liệu"),
            new AuditAction("DATABASE_RESTORE", "Khôi phục cơ sở dữ liệu"),
            new AuditAction("DATABASE_RESTORE_ROLLBACK", "Hoàn tác khôi phục cơ sở dữ liệu"),
            new AuditAction("DATABASE_RESTORE_FAILED", "Khôi phục chưa được xác minh"),
            new AuditAction("CREATE_TIME_BLOCK", "Khóa khoảng thời gian"),
            new AuditAction("CLEAR_TIME_BLOCK", "Mở khoảng thời gian"),
            new AuditAction("CO_PROPOSAL_CREATE", "Đề xuất đồng coi thi"),
            new AuditAction("CO_PROPOSAL_PEER_CONFIRM", "Đồng ý đề xuất đồng coi"),
            new AuditAction("CO_PROPOSAL_PEER_REJECT", "Từ chối đề xuất đồng coi"),
            new AuditAction("CO_PROPOSAL_OFFICER_REJECT", "Khảo thí từ chối đề xuất đồng coi"),
            new AuditAction("CO_PROPOSAL_CANCEL", "Hủy đề xuất đồng coi"),
            new AuditAction("CO_PROPOSAL_STALE", "Đề xuất đồng coi hết hiệu lực"),
            new AuditAction("CO_PROPOSAL_ROSTER", "Thay giám thị đồng coi"),
            new AuditAction("CO_PROPOSAL_APPLY", "Duyệt và áp dụng đề xuất đồng coi"),
            new AuditAction("CO_PROPOSAL_DRAFT_DELETE", "Dọn đề xuất khi xóa ca nháp"));

    private final AuditLogService audit;
    private final AuditLogExportService exports;

    @GetMapping
    public String list(@Valid @ModelAttribute("query") AuditQuery query, BindingResult validation,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Model model, HttpServletResponse response) {
        model.addAttribute("actions", ACTIONS);
        model.addAttribute("actionLabels", ACTIONS.stream().collect(java.util.stream.Collectors.toMap(AuditAction::value, AuditAction::label)));
        int safePage=Math.max(0,page);
        int safeSize=Math.min(Math.max(1,size),100);
        model.addAttribute("selectedSize",safeSize);
        validateDateRange(query, validation);
        if (validation.hasErrors()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        } else {
            model.addAttribute("results", audit.searchAuditLogs(query.filter(), safePage, safeSize));
        }
        return "mvc/admin/audit-logs";
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@Valid @ModelAttribute("query") AuditQuery query, BindingResult validation,
            @RequestParam(defaultValue = "xlsx") String format) {
        validateDateRange(query, validation);
        if (validation.hasErrors()) {
            throw new BusinessException(HttpServletResponse.SC_BAD_REQUEST, "Bộ lọc nhật ký không hợp lệ.");
        }
        if (!"pdf".equalsIgnoreCase(format) && !"xlsx".equalsIgnoreCase(format)) {
            throw new BusinessException(HttpServletResponse.SC_BAD_REQUEST, "Chỉ hỗ trợ định dạng PDF hoặc XLSX.");
        }
        boolean pdf = "pdf".equalsIgnoreCase(format);
        byte[] bytes = pdf ? exports.exportToPdf(query.filter()) : exports.exportToExcel(query.filter());
        MediaType mime = pdf ? MediaType.APPLICATION_PDF
                : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        return ResponseEntity.ok()
                .contentType(mime)
                .header("Content-Disposition", ContentDisposition.attachment()
                        .filename("nhat-ky-thao-tac-lich-thi." + (pdf ? "pdf" : "xlsx")).build().toString())
                .body(bytes);
    }

    private static void validateDateRange(AuditQuery query, BindingResult validation) {
        if (query.getFromDate() != null && query.getToDate() != null
                && query.getFromDate().isAfter(query.getToDate())) {
            validation.rejectValue("toDate", "audit.invalidRange", "Thời điểm kết thúc phải từ thời điểm bắt đầu trở đi.");
        }
    }

    public record AuditAction(String value, String label) {}

    @Getter
    @Setter
    public static class AuditQuery {
        @Positive(message = "ID tài khoản phải là số nguyên dương.")
        private Long userId;
        @Size(max = 100, message = "Mã hành động không được vượt quá 100 ký tự.")
        private String action;
        @Size(max = 200, message = "Từ khóa không được vượt quá 200 ký tự.")
        private String keyword;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        private LocalDateTime fromDate;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        private LocalDateTime toDate;

        AuditFilterDTO filter() {
            return AuditFilterDTO.builder()
                    .userId(userId).action(StringUtils.hasText(action) ? action.strip() : null)
                    .keyword(StringUtils.hasText(keyword) ? keyword.strip() : null)
                    .fromDate(fromDate).toDate(toDate).build();
        }
    }
}
