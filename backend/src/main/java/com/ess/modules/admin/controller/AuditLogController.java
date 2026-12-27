package com.ess.modules.admin.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.dto.PageResponse;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.ess.modules.admin.service.AuditLogExportService;
import com.ess.modules.admin.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/audit-logs")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class AuditLogController {

    private final AuditLogService auditLogService;
    private final AuditLogExportService auditLogExportService;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<AuditLogDTO>>> searchAuditLogs(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        AuditFilterDTO filter = AuditFilterDTO.builder()
                .userId(userId)
                .action(action)
                .keyword(keyword)
                .fromDate(fromDate)
                .toDate(toDate)
                .build();
        return ResponseEntity.ok(ApiResponse.ok(auditLogService.searchAuditLogs(filter, page, size)));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportAuditLogs(
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime toDate
    ) {
        AuditFilterDTO filter = AuditFilterDTO.builder()
                .userId(userId)
                .action(action)
                .keyword(keyword)
                .fromDate(fromDate)
                .toDate(toDate)
                .build();

        boolean isPdf = "pdf".equalsIgnoreCase(format);
        byte[] content = isPdf
                ? auditLogExportService.exportToPdf(filter)
                : auditLogExportService.exportToExcel(filter);

        String filename = isPdf ? "nhat-ky-thao-tac-lich-thi.pdf" : "nhat-ky-thao-tac-lich-thi.xlsx";
        MediaType mediaType = isPdf
                ? MediaType.APPLICATION_PDF
                : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(content);
    }
}
