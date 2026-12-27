package com.ess.modules.student.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.service.StudentPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/student")
@RequiredArgsConstructor
public class StudentPortalController {

    private final StudentPortalService studentPortalService;
    private static final Pattern SAFE_MSSV_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

    @GetMapping("/exams")
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public ResponseEntity<ApiResponse<List<StudentPersonalExamDTO>>> getMyExams(
            Authentication authentication,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) Integer slot,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String room,
            @RequestParam(required = false) String faculty
    ) {
        String mssv = authentication.getName();
        boolean hasFilter = (semester != null && !semester.isBlank())
                || (batch != null && !batch.isBlank())
                || (date != null && !date.isBlank())
                || slot != null
                || (subject != null && !subject.isBlank())
                || (room != null && !room.isBlank())
                || (faculty != null && !faculty.isBlank());
        List<StudentPersonalExamDTO> exams = hasFilter
                ? studentPortalService.getMyExamSchedule(
                        mssv, semester, batch, date, slot, subject, room, faculty)
                : studentPortalService.getMyExamSchedule(mssv);
        String message = exams.isEmpty()
                ? "Sinh viên chưa có lịch thi được công bố"
                : "Lấy lịch thi cá nhân thành công";
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .body(ApiResponse.ok(exams, message));
    }

    @GetMapping("/exams/export")
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public ResponseEntity<byte[]> exportMyExamsExcel(Authentication authentication) {
        String mssv = authentication.getName();
        byte[] bytes = studentPortalService.exportMyExamScheduleExcel(mssv);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("lich-thi-ca-nhan-" + mssv + ".xlsx")
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @GetMapping("/exams/lookup/{mssv}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)")
    public ResponseEntity<ApiResponse<List<StudentPersonalExamDTO>>> lookupByMssv(@PathVariable String mssv) {
        List<StudentPersonalExamDTO> exams = studentPortalService.lookupExamScheduleByMssv(mssv);
        String message = exams.isEmpty()
                ? "Sinh viên chưa có lịch thi được công bố"
                : "Tra cứu lịch thi cá nhân thành công";
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .body(ApiResponse.ok(exams, message));
    }

    @GetMapping("/exams/export-pdf")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and (#mssv == null or #mssv.isBlank() or #mssv == authentication.name))")
    public ResponseEntity<byte[]> exportMyExamsPdf(
            Authentication authentication,
            @RequestParam(required = false) String mssv
    ) {
        String targetMssv = (mssv != null && !mssv.isBlank()) ? mssv.trim() : authentication.getName();
        if (!SAFE_MSSV_PATTERN.matcher(targetMssv).matches()) {
            throw new com.ess.common.exception.BusinessException("MSSV không hợp lệ");
        }
        byte[] bytes = studentPortalService.exportMyExamSchedulePdf(targetMssv);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("lich-thi-ca-nhan-" + targetMssv + ".pdf")
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @GetMapping("/profile")
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public ResponseEntity<ApiResponse<StudentProfileDTO>> getMyProfile(Authentication authentication) {
        String mssv = authentication.getName();
        StudentProfileDTO profile = studentPortalService.getMyProfile(mssv);
        return ResponseEntity.ok(ApiResponse.ok(profile, "Lấy thông tin sinh viên thành công"));
    }
}
