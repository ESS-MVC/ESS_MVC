package com.ess.modules.admin.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.*;
import com.ess.modules.admin.service.SystemAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class SystemAdminController {

    private final SystemAdminService systemAdminService;

    @GetMapping("/backups")
    public ResponseEntity<ApiResponse<BackupOverviewDTO>> listBackups() {
        return ResponseEntity.ok(ApiResponse.ok(
                systemAdminService.getBackupOverview(),
                "Lấy danh sách sao lưu cơ sở dữ liệu thành công"));
    }

    @PostMapping("/backup")
    public ResponseEntity<ApiResponse<BackupRecordDTO>> triggerManualBackup(
            @RequestBody(required = false) Map<String, String> body,
            Authentication authentication
    ) {
        String note = body != null ? body.get("note") : null;
        String actor = authentication != null ? authentication.getName() : "admin";
        BackupRecordDTO record = systemAdminService.createBackup("MANUAL", actor, note);
        return ResponseEntity.ok(ApiResponse.ok(record, "Sao lưu cơ sở dữ liệu thành công"));
    }

    @PostMapping("/backups/{backupId}/restore")
    public ResponseEntity<ApiResponse<Void>> restoreByBackupId(
            @PathVariable Long backupId,
            @RequestBody RestoreBackupRequestDTO request,
            Authentication authentication
    ) {
        String adminUsername = authentication != null ? authentication.getName() : "admin";
        systemAdminService.restoreFromBackupId(
                backupId,
                adminUsername,
                request != null ? request.getAdminPassword() : null,
                request != null ? request.getConfirmationToken() : null
        );
        return ResponseEntity.ok(ApiResponse.ok(null, "Khôi phục cơ sở dữ liệu an toàn thành công"));
    }

    @PostMapping("/restore")
    public ResponseEntity<ApiResponse<String>> restoreDatabase(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "adminPassword", required = false) String adminPassword,
            @RequestParam(value = "confirmationToken", required = false) String confirmationToken,
            Authentication authentication
    ) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("File khôi phục cơ sở dữ liệu không được để trống");
        }
        String originalFilename = file.getOriginalFilename();
        if (!StringUtils.hasText(originalFilename)
                || !originalFilename.toLowerCase(Locale.ROOT).endsWith(".sql")) {
            throw new BusinessException("Chỉ chấp nhận file sao lưu định dạng .sql");
        }

        File tempFile = null;
        try {
            tempFile = File.createTempFile("restore_", ".sql");
            file.transferTo(tempFile);
            String adminUsername = authentication != null ? authentication.getName() : "admin";
            systemAdminService.restoreFromUploadedSql(
                    tempFile,
                    originalFilename,
                    adminUsername,
                    adminPassword,
                    confirmationToken
            );
            String message = "Khôi phục cơ sở dữ liệu thành công từ file: " + originalFilename;
            return ResponseEntity.ok(ApiResponse.ok(originalFilename, message));
        } catch (IOException e) {
            throw new BusinessException("Không thể đọc file khôi phục: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile.toPath());
                } catch (IOException ignored) {
                }
            }
        }
    }

}
