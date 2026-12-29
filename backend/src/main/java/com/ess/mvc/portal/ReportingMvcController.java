package com.ess.mvc.portal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.report.service.ReportExportService;
import com.ess.modules.report.service.ReportService;
import com.ess.modules.schedule.dto.MasterScheduleExportFilter;
import com.ess.modules.schedule.service.ScheduleExportService;
import com.ess.mvc.schedule.ScheduleDownloadResponses;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDate;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mvc/reports")
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class ReportingMvcController {
    private final ReportService service;
    private final ReportExportService reports;
    private final ScheduleExportService schedules;

    @GetMapping({"", "/"})
    public String overview(@RequestParam(required = false) Long scheduleId,
            @RequestParam(required = false) String building,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("overview", service.getOverview(scheduleId, building, fromDate, toDate));
        return "mvc/portal/reports";
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) Long scheduleId, @RequestParam(required = false) String building,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        boolean pdf = "pdf".equalsIgnoreCase(format);
        byte[] content = pdf ? reports.exportToPdf(scheduleId, building, fromDate, toDate)
                : reports.exportToExcel(scheduleId, building, fromDate, toDate);
        return ScheduleDownloadResponses.download(content, "bao-cao-thong-ke-ky-thi", pdf);
    }

    @GetMapping("/master-export")
    public ResponseEntity<byte[]> masterExport(@RequestParam Long scheduleId,
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) String faculty,
            @RequestParam(required = false) String department,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate examDate,
            @RequestParam(required = false) Integer timeSlot, @RequestParam(required = false) String subject) {
        department = normalizedDepartmentId(department);
        boolean pdf = ScheduleDownloadResponses.pdf(format);
        var filter = MasterScheduleExportFilter.builder().faculty(faculty).department(department)
                .examDate(examDate).timeSlot(timeSlot).subjectKeyword(subject).build();
        byte[] content = pdf ? schedules.exportMasterSchedulePdf(scheduleId, filter)
                : schedules.exportMasterScheduleExcel(scheduleId, filter);
        return ScheduleDownloadResponses.download(content, "lich-thi-tong-the-" + scheduleId, pdf);
    }

    private String normalizedDepartmentId(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        if (text.matches("[0-9]{1,19}")) {
            try {
                long id = Long.parseLong(text);
                if (id > 0) return Long.toString(id);
            } catch (NumberFormatException ignored) { }
        }
        throw new BusinessException(400, "ID bộ môn phải là số nguyên dương trong phạm vi BIGINT.");
    }
}
