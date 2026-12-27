package com.ess.modules.lecturer.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.dto.PageResponse;
import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.LecturerService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/lecturers")
@RequiredArgsConstructor
public class LecturerController {

    private final LecturerService lecturerService;
    private final LecturerExcelImportService lecturerExcelImportService;

    private static final int DEFAULT_PAGE_SIZE = 20;

    /**
     * GET /api/v1/lecturers?facultyId=&departmentId=&active=&keyword=&page=0&size=20
     * - Co page hoac size: tra ve PageResponse (phan trang).
     * - Khong co page lan size: tra ve toan bo danh sach (mang) de giu tuong thich voi giao dien hien tai.
     */
    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Object>> getLecturers(
            @RequestParam(required = false) Long facultyId,
            @RequestParam(required = false) Long departmentId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        if (page == null && size == null) {
            return ResponseEntity.ok(ApiResponse.<Object>ok(
                    lecturerService.searchAllLecturers(facultyId, departmentId, active, keyword),
                    "Lấy danh sách giảng viên thành công"));
        }
        PageResponse<LecturerDTO> paged = lecturerService.searchLecturers(facultyId, departmentId, active, keyword,
                page != null ? page : 0, size != null ? size : DEFAULT_PAGE_SIZE);
        return ResponseEntity.ok(ApiResponse.<Object>ok(paged, "Lấy danh sách giảng viên thành công"));
    }

        @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<LecturerDTO>> getLecturerById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(lecturerService.getLecturerById(id)));
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<LecturerDTO>> createLecturer(@Valid @RequestBody LecturerDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(lecturerService.createLecturer(dto), "Thêm mới giảng viên thành công"));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ExcelImportResultDTO>> importLecturersExcel(
            @RequestParam("file") MultipartFile file) {
        ExcelImportResultDTO result = lecturerExcelImportService.importLecturersFromExcel(file);
        if (result.getFailedRows() > 0) {
            return ResponseEntity.badRequest().body(
                    ApiResponse.<ExcelImportResultDTO>builder()
                            .success(false)
                            .message("Dữ liệu file Excel không hợp lệ tại " + result.getFailedRows() + " dòng")
                            .data(result)
                            .errors(result.getErrors())
                            .build()
            );
        }
        return ResponseEntity.ok(ApiResponse.ok(result,
                "Đã import thành công " + result.getImportedRows() + " cán bộ coi thi"));
    }

    @GetMapping("/import/template")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<byte[]> downloadImportTemplate() {
        byte[] bytes = lecturerExcelImportService.generateTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("danh_sach_giang_vien_mau_QNU.xlsx")
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<LecturerDTO>> updateLecturer(@PathVariable Long id, @Valid @RequestBody LecturerDTO dto) {
        return ResponseEntity.ok(ApiResponse.ok(lecturerService.updateLecturer(id, dto), "Cập nhật giảng viên thành công"));
    }

    /** Ngung phan cong giang vien (chuyen sang khong hoat dong). */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Void>> deactivateLecturer(@PathVariable Long id) {
        lecturerService.deactivateLecturer(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Đã ngừng phân công giảng viên"));
    }

    @PatchMapping("/{id}/quota")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Void>> configureDutyQuota(@PathVariable Long id, @RequestParam int quota) {
        lecturerService.configureDutyQuota(id, quota);
        return ResponseEntity.ok(ApiResponse.ok(null, "Cập nhật định mức ca coi thi thành công"));
    }

    /** Dang ky ca ban (giu duong dan cu, teacherId nam trong body). */
    @PostMapping("/busy-time")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<ApiResponse<BusyTimeDTO>> registerBusyTime(@Valid @RequestBody BusyTimeDTO busyTime) {
        if (busyTime.getTeacherId() == null) {
            throw new BusinessException("Mã giảng viên không được để trống");
        }
        checkTeacherOwnership(busyTime.getTeacherId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(lecturerService.registerBusyTime(busyTime), "Ghi nhận ca bận thành công"));
    }

    /** Dang ky ca ban cho giang vien {id} (teacherId lay tu duong dan). */
    @PostMapping("/{id}/busy-times")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<ApiResponse<BusyTimeDTO>> registerBusyTimeForLecturer(@PathVariable Long id,
                                                                               @Valid @RequestBody BusyTimeDTO busyTime) {
        checkTeacherOwnership(id);
        busyTime.setTeacherId(id);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(lecturerService.registerBusyTime(busyTime), "Ghi nhận ca bận thành công"));
    }

    @GetMapping("/{id}/busy-times")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<ApiResponse<List<BusyTimeDTO>>> getBusyTimes(@PathVariable Long id) {
        checkTeacherOwnership(id);
        return ResponseEntity.ok(ApiResponse.ok(lecturerService.getBusyTimes(id), "Lấy danh sách ca bận thành công"));
    }

    @DeleteMapping("/{id}/busy-times/{busyTimeId}")
    @PreAuthorize("hasAnyRole('EXAM_OFFICER', 'TEACHER')")
    public ResponseEntity<ApiResponse<Void>> deleteBusyTime(@PathVariable Long id,
                                                            @PathVariable Long busyTimeId) {
        checkTeacherOwnership(id);
        lecturerService.deleteBusyTime(id, busyTimeId);
        return ResponseEntity.ok(ApiResponse.ok(null, "Đã hủy ca bận"));
    }

    private void checkTeacherOwnership(Long id) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return;
        }
        boolean isPrivileged = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_EXAM_OFFICER"));
        if (!isPrivileged) {
            LecturerDTO lecturer = lecturerService.getLecturerById(id);
            if (lecturer != null && lecturer.getTeacherCode() != null && !lecturer.getTeacherCode().equalsIgnoreCase(authentication.getName())) {
                throw new AccessDeniedException("Bạn không có quyền thao tác trên ca bận của giảng viên khác");
            }
        }
    }
}