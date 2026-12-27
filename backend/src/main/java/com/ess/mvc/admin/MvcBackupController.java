package com.ess.mvc.admin;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.BackupOverviewDTO;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.admin.service.BackupEligibilityException;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ContentDisposition;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

@Controller
@RequestMapping("/mvc/admin/backups")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
@Slf4j
public class MvcBackupController {

    private final SystemAdminService backups;

    @GetMapping
    public String catalog(@RequestParam(required = false) Long restoreId,
            Model model, HttpServletResponse response) {
        BackupOverviewDTO overview = backups.getBackupOverview();
        model.addAttribute("overview", overview);
        model.addAttribute("confirmation", SystemAdminService.REQUIRED_CONFIRMATION_TOKEN);
        if (restoreId != null) {
            BackupRecordDTO record = overview.getItems().stream()
                    .filter(item -> restoreId.equals(item.getId()))
                    .findFirst().orElse(null);
            if (record == null) {
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                model.addAttribute("error", "Không tìm thấy bản sao lưu trong danh mục.");
            } else if (!overview.isMaintenanceMode()) {
                model.addAttribute("restoreTarget", record);
            }
        }
        return "mvc/admin/backups";
    }

    @GetMapping("/{backupId}/download")
    public String download(@PathVariable Long backupId, Model model, HttpServletResponse response) {
        try (var artifact = backups.openVerifiedDownload(backupId)) {
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader("Content-Disposition", ContentDisposition.attachment().filename(artifact.fileName()).build().toString());
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLengthLong(artifact.size());
            artifact.writeTo(response.getOutputStream());
            response.flushBuffer();
            return null; // response handled directly; never render a template into SQL
        } catch (BusinessException failure) {
            if (response.isCommitted()) return null;
            return errorResult(failure.getCode(), failureMessage(failure), model, response);
        } catch (IOException failure) {
            log.warn("Không thể hoàn tất truyền tệp sao lưu.");
            if (response.isCommitted()) return null; // truncated response, never claim success
            response.reset();
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            return errorResult(409, "Không thể truyền tệp sao lưu. Kiểm tra lại danh mục.", model, response);
        }
    }

    @PostMapping
    public String create(@RequestParam(required = false) String note,
            Authentication actor, RedirectAttributes redirect, Model model, HttpServletResponse response) {
        String normalizedNote = StringUtils.hasText(note) ? note.strip() : null;
        if (normalizedNote != null && normalizedNote.codePointCount(0, normalizedNote.length()) > 500) {
            return errorResult(HttpServletResponse.SC_BAD_REQUEST, "Ghi chú không được vượt quá 500 ký tự.",
                    model, response);
        }
        try {
            backups.createBackup("MANUAL", actor.getName(), normalizedNote);
            redirect.addFlashAttribute("success", "Đã tạo bản sao lưu cơ sở dữ liệu.");
            return "redirect:/mvc/admin/backups";
        } catch (BusinessException failure) {
            return errorResult(failure.getCode(), "Không thể tạo bản sao lưu. Kiểm tra cấu hình sao lưu và thử lại.",
                    model, response);
        }
    }

    @PostMapping("/{backupId}/restore")
    public String restoreFromCatalog(@PathVariable Long backupId,
            @RequestParam(required = false) String adminPassword,
            @RequestParam(required = false) String confirmationToken,
            Authentication actor, Model model, HttpServletResponse response) {
        return executeRestore(() -> backups.restoreFromBackupId(
                backupId, actor.getName(), adminPassword, confirmationToken), model, response);
    }

    @PostMapping(value = "/restore/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public String restoreFromUpload(@RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(required = false) String adminPassword,
            @RequestParam(required = false) String confirmationToken,
            Authentication actor, Model model, HttpServletResponse response) {
        String filename = file == null ? null : file.getOriginalFilename();
        if (file == null || file.isEmpty() || !StringUtils.hasText(filename)
                || !filename.toLowerCase(Locale.ROOT).endsWith(".sql")) {
            return errorResult(HttpServletResponse.SC_BAD_REQUEST, "Chọn một tệp sao lưu .sql không rỗng.",
                    model, response);
        }
        String label = safeAuditLabel(filename);
        return executeRestore(() -> {
            Path staged = null;
            try {
                // Never use the client-supplied name as a filesystem path.
                staged = Files.createTempFile("ess-mvc-restore-", ".sql");
                try (InputStream uploaded = file.getInputStream()) {
                    Files.copy(uploaded, staged, StandardCopyOption.REPLACE_EXISTING);
                }
                backups.restoreFromUploadedSql(staged.toFile(), label, actor.getName(),
                        adminPassword, confirmationToken);
            } catch (IOException failure) {
                throw new BusinessException(HttpServletResponse.SC_BAD_REQUEST, "Không đọc được tệp sao lưu.");
            } finally {
                if (staged != null) {
                    try {
                        Files.deleteIfExists(staged);
                    } catch (IOException cleanupFailure) {
                        // The restore outcome must not be confused with a staging cleanup failure.
                        log.warn("Không thể dọn tệp khôi phục tạm.");
                    }
                }
            }
        }, model, response);
    }

    private String executeRestore(Runnable restore, Model model, HttpServletResponse response) {
        try {
            restore.run();
        } catch (BusinessException failure) {
            return errorResult(failure.getCode(), failureMessage(failure), model, response);
        }
        // Restore revokes sessions. Render confirmation without relying on a surviving flash/session.
        model.addAttribute("success", true);
        model.addAttribute("message", "Đã khôi phục cơ sở dữ liệu. Đăng nhập lại để tiếp tục.");
        return "mvc/admin/operation-result";
    }

    private static String failureMessage(BusinessException failure) {
        if (failure instanceof BackupEligibilityException eligibility) {
            return switch (eligibility.getReason()) {
                case CHECKSUM -> "Kiểm tra SHA-256 thất bại: tệp đã thay đổi hoặc không khớp kích thước và mã băm trong danh mục.";
                case CATALOG -> "Không xác minh được bản sao trong danh mục. Hãy chọn tệp SQL khớp SHA-256 của danh mục sao lưu.";
                case SCHEMA -> "Không xác minh được phiên bản cấu trúc dữ liệu phù hợp. Hãy tạo bản sao mới hoặc chuyển đổi bản cũ trong môi trường cô lập.";
                case FLYWAY -> "Tệp chứa hoặc chưa xác minh được lịch sử Flyway; không đủ điều kiện khôi phục.";
                case SESSION_DATA -> "Chưa xác minh được bản sao không chứa dữ liệu phiên đăng nhập.";
                case FILE -> "Tệp sao lưu không còn tồn tại hoặc không thuộc kho sao lưu của hệ thống.";
                case CONFIRMATION -> "Nhập chính xác chuỗi CONFIRM_RESTORE.";
                case PASSWORD -> "Vui lòng nhập lại mật khẩu quản trị viên.";
                case MAINTENANCE -> "Hệ thống đang bảo trì. Vui lòng kiểm tra lại trạng thái.";
            };
        }
        return switch (failure.getCode()) {
            case 403 -> "Không xác thực được mật khẩu quản trị viên hoặc không có quyền thực hiện.";
            case 404 -> "Bản sao lưu không còn trong danh mục.";
            case 409 -> "Bản sao lưu chưa đủ điều kiện xác minh hoặc hệ thống đang bảo trì. "
                    + "Hãy kiểm tra danh mục, SHA-256 và phiên bản cấu trúc dữ liệu.";
            case 503 -> "Chưa xác nhận được trạng thái an toàn của hệ thống. Kiểm tra chế độ bảo trì trước khi thử lại.";
            default -> "Không xác nhận được kết quả thao tác. Kiểm tra tệp, chuỗi xác nhận và nhật ký trước khi thử lại.";
        };
    }

    private String errorResult(int status, String message, Model model, HttpServletResponse response) {
        response.setStatus(status);
        model.addAttribute("success", false);
        model.addAttribute("message", message);
        model.addAttribute("maintenance", backups.isMaintenanceMode());
        return "mvc/admin/operation-result";
    }

    static String safeAuditLabel(String filename) {
        String name = filename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        return name.length() <= 140 && name.matches("[\\p{L}\\p{N}._ -]+")
                ? name : "tep-sao-luu-tai-len.sql";
    }
}
