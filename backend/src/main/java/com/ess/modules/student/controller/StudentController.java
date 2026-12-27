package com.ess.modules.student.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.dto.FlagDetectionSummaryResponse;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/students")
@RequiredArgsConstructor
@Tag(name = "Student Management", description = "Quản lý và import danh sách sinh viên")
public class StudentController {

    private final StudentService studentService;
    private final StudentFlagDetectionService flagDetectionService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    @Operation(summary = "Lấy danh sách tất cả lượt đăng ký dự thi của sinh viên")
    public ResponseEntity<ApiResponse<List<StudentDTO>>> getAllStudents() {
        return ResponseEntity.ok(ApiResponse.ok(studentService.getAllRegistrations(), "Lấy danh sách sinh viên thành công"));
    }

    @GetMapping("/{mssv}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)")
    @Operation(summary = "Tra cứu danh sách môn dự thi theo MSSV")
    public ResponseEntity<ApiResponse<List<StudentDTO>>> getByMssv(@PathVariable String mssv) {
        return ResponseEntity.ok(ApiResponse.ok(studentService.getRegistrationsByMssv(mssv), "Tra cứu thành công"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Operation(summary = "Cập nhật thông tin sinh viên dự thi")
    public ResponseEntity<ApiResponse<StudentDTO>> updateStudentRegistration(
            @PathVariable("id") Long id,
            @Valid @RequestBody UpdateStudentRegistrationRequest request
    ) {
        StudentDTO updated = studentService.updateRegistration(id, request);
        return ResponseEntity.ok(ApiResponse.ok(updated, "Cập nhật thông tin sinh viên dự thi thành công"));
    }

    @PostMapping(value = "/import", params = "!semesterId")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Operation(summary = "Import nhanh danh sách sinh viên dự thi từ Excel")
    public ResponseEntity<ApiResponse<Integer>> importStudentsExcel(@RequestParam("file") MultipartFile file) {
        int count = studentService.importStudentsFromExcel(file);
        return ResponseEntity.ok(ApiResponse.ok(count, "Đã import và đối soát thành công " + count + " sinh viên"));
    }

    @PostMapping(value = "/import", params = "semesterId", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Operation(
            summary = "Import danh sách sinh viên từ file Excel theo học kỳ",
            description = "Đọc file Excel, kiểm tra tính toàn vẹn và import danh sách sinh viên kèm học phần theo kỳ thi với giao dịch ACID toàn vẹn"
    )
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "Import danh sách sinh viên thành công",
                    content = @Content(schema = @Schema(implementation = ApiResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "400",
                    description = "Dữ liệu file Excel không hợp lệ hoặc thiếu dữ liệu",
                    content = @Content(schema = @Schema(implementation = ApiResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "403",
                    description = "Không có quyền thực hiện thao tác (Yêu cầu vai trò EXAM_OFFICER)"
            )
    })
    public ResponseEntity<ApiResponse<StudentImportResultResponse>> importStudents(
            @Parameter(description = "File Excel chứa danh sách sinh viên (.xlsx, .xls)", required = true)
            @RequestParam("file") MultipartFile file,
            @Parameter(description = "Mã học kỳ (VD: 2024.1, HK126)", required = true)
            @RequestParam("semesterId") String semesterId
    ) {
        StudentImportResultResponse result = studentService.importStudentsFromExcel(file, semesterId);

        if (result.getFailedRows() > 0) {
            return ResponseEntity.badRequest().body(
                    ApiResponse.<StudentImportResultResponse>builder()
                            .success(false)
                            .message("Dữ liệu file Excel không hợp lệ tại " + result.getFailedRows() + " dòng")
                            .data(result)
                            .errors(result.getErrors())
                            .build()
            );
        }

        return ResponseEntity.ok(ApiResponse.ok(result, "Import danh sách sinh viên thành công"));
    }

    @PostMapping("/detect-flags")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Operation(
            summary = "Nhận diện và gắn cờ sinh viên học ghép, học lại, học vượt",
            description = "Tự động phân loại đăng ký học phần theo các cờ REGULAR, RETAKE, ADVANCED, COMPOSITE để chống xung đột lịch thi HC-01"
    )
    public ResponseEntity<ApiResponse<FlagDetectionSummaryResponse>> detectFlags(
            @Parameter(description = "Mã học kỳ (VD: 2024.1)", required = true)
            @RequestParam("semesterId") String semesterId
    ) {
        FlagDetectionSummaryResponse summary = flagDetectionService.detectAndFlagEnrollments(semesterId);
        return ResponseEntity.ok(ApiResponse.ok(summary, "Nhận diện và gắn cờ thành công"));
    }

    @GetMapping("/special-cases")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    @Operation(
            summary = "Lấy danh sách sinh viên đặc thù",
            description = "Lấy danh sách sinh viên học lại, học vượt, học ghép có phân trang và bộ lọc theo loại cờ"
    )
    public ResponseEntity<ApiResponse<PageResponse<StudentEnrollmentResponse>>> getSpecialCases(
            @Parameter(description = "Mã học kỳ (VD: 2024.1)", required = true)
            @RequestParam("semesterId") String semesterId,
            @Parameter(description = "Loại cờ (RETAKE, ADVANCED, COMPOSITE). Bỏ trống để lấy tất cả")
            @RequestParam(value = "type", required = false) EnrollmentType type,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        PageResponse<StudentEnrollmentResponse> result = flagDetectionService.getSpecialCases(semesterId, type, pageable);
        return ResponseEntity.ok(ApiResponse.ok(result, "Lấy danh sách sinh viên đặc thù thành công"));
    }

    @PutMapping("/enrollments/{id}/flag")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    @Operation(
            summary = "Điều chỉnh thủ công loại cờ sinh viên",
            description = "Cán bộ Khảo thí điều chỉnh thủ công loại cờ và lý do cho sinh viên, đánh dấu isManuallyOverridden = true"
    )
    public ResponseEntity<ApiResponse<StudentEnrollmentResponse>> overrideFlag(
            @Parameter(description = "ID bản ghi đăng ký học phần", required = true)
            @PathVariable("id") Long id,
            @Valid @RequestBody OverrideFlagRequest request
    ) {
        StudentEnrollmentResponse response = flagDetectionService.overrideFlag(id, request);
        return ResponseEntity.ok(ApiResponse.ok(response, "Điều chỉnh cờ thành công"));
    }
}
