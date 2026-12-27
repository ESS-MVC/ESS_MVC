package com.ess.modules.lecturer.controller;

import com.ess.modules.lecturer.service.TeacherDutyFilter;
import com.ess.common.dto.ApiResponse;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.service.TeacherDutyExportPortalService;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/invigilators")
@RequiredArgsConstructor
public class TeacherPortalController {

    private final TeacherDutyPortalService teacherDutyPortalService;
    private final TeacherDutyExportPortalService teacherDutyExportPortalService;

    @GetMapping("/my-summary")
    @PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
    public ResponseEntity<ApiResponse<TeacherPortalSummaryDTO>> getMySummary(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.ok(
                teacherDutyPortalService.getMySummary(authentication.getName()),
                "Lấy thông tin tổng quan giảng viên thành công"
        ));
    }

    @GetMapping("/my-duties")
    @PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
    public ResponseEntity<ApiResponse<List<TeacherDutyDTO>>> getMyDuties(
            Authentication authentication,
            @RequestParam(required = false, defaultValue = "ALL") String range,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String academicTerm,
            @RequestParam(required = false) Long examScheduleId,
            @RequestParam(required = false) Integer timeSlot,
            @RequestParam(required = false) String subjectCode,
            @RequestParam(required = false) String roomCode,
            @RequestParam(required = false) String faculty
    ) {
        TeacherDutyFilter filter = TeacherDutyFilter.of(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty
        );
        return ResponseEntity.ok(ApiResponse.ok(
                teacherDutyPortalService.getMyDuties(authentication.getName(), filter),
                "Lấy lịch coi thi cá nhân thành công"
        ));
    }

    @GetMapping("/my-duties/export")
    @PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
    public ResponseEntity<byte[]> exportMyDutiesExcel(
            Authentication authentication,
            @RequestParam(required = false, defaultValue = "ALL") String range,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String academicTerm,
            @RequestParam(required = false) Long examScheduleId,
            @RequestParam(required = false) Integer timeSlot,
            @RequestParam(required = false) String subjectCode,
            @RequestParam(required = false) String roomCode,
            @RequestParam(required = false) String faculty
    ) {
        String code = authentication.getName();
        byte[] bytes = teacherDutyExportPortalService.exportMyDutiesExcel(code, buildFilter(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty));
        return fileResponse(
                bytes,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "lich-coi-thi-ca-nhan-" + code + ".xlsx"
        );
    }

    @GetMapping("/my-duties/export-pdf")
    @PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
    public ResponseEntity<byte[]> exportMyDutiesPdf(
            Authentication authentication,
            @RequestParam(required = false, defaultValue = "ALL") String range,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String academicTerm,
            @RequestParam(required = false) Long examScheduleId,
            @RequestParam(required = false) Integer timeSlot,
            @RequestParam(required = false) String subjectCode,
            @RequestParam(required = false) String roomCode,
            @RequestParam(required = false) String faculty
    ) {
        String code = authentication.getName();
        byte[] bytes = teacherDutyExportPortalService.exportMyDutiesPdf(code, buildFilter(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty));
        return fileResponse(bytes, MediaType.APPLICATION_PDF_VALUE, "lich-coi-thi-ca-nhan-" + code + ".pdf");
    }

    @GetMapping("/my-duties/export-ics")
    @PreAuthorize("hasAnyRole('TEACHER', 'ADMIN')")
    public ResponseEntity<byte[]> exportMyDutiesIcs(
            Authentication authentication,
            @RequestParam(required = false, defaultValue = "ALL") String range,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String academicTerm,
            @RequestParam(required = false) Long examScheduleId,
            @RequestParam(required = false) Integer timeSlot,
            @RequestParam(required = false) String subjectCode,
            @RequestParam(required = false) String roomCode,
            @RequestParam(required = false) String faculty
    ) {
        String code = authentication.getName();
        byte[] bytes = teacherDutyExportPortalService.exportMyDutiesIcs(code, buildFilter(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty));
        return fileResponse(bytes, "text/calendar; charset=UTF-8", "lich-coi-thi-ca-nhan-" + code + ".ics");
    }

    private TeacherDutyFilter buildFilter(
            String range,
            String date,
            String academicTerm,
            Long examScheduleId,
            Integer timeSlot,
            String subjectCode,
            String roomCode,
            String faculty
    ) {
        return TeacherDutyFilter.of(
                range, date, academicTerm, examScheduleId, timeSlot, subjectCode, roomCode, faculty
        );
    }

    private ResponseEntity<byte[]> fileResponse(byte[] bytes, String contentType, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(contentType));
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
