package com.ess.modules.report.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.report.dto.ReportOverviewDTO;
import com.ess.modules.report.service.ReportExportService;
import com.ess.modules.report.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/reports")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class ReportController {

    private final ReportService reportService;
    private final ReportExportService reportExportService;

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<ReportOverviewDTO>> getOverview(
            @RequestParam(required = false) Long scheduleId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        ReportOverviewDTO overview = reportService.getOverview(scheduleId, building, fromDate, toDate);
        return ResponseEntity.ok(ApiResponse.ok(overview));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportReport(
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) Long scheduleId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        boolean isPdf = "pdf".equalsIgnoreCase(format);
        byte[] content = isPdf
                ? reportExportService.exportToPdf(scheduleId, building, fromDate, toDate)
                : reportExportService.exportToExcel(scheduleId, building, fromDate, toDate);

        String filename = isPdf ? "bao-cao-thong-ke-ky-thi.pdf" : "bao-cao-thong-ke-ky-thi.xlsx";
        MediaType mediaType = isPdf
                ? MediaType.APPLICATION_PDF
                : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(content);
    }
}
