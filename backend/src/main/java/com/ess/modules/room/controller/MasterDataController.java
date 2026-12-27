package com.ess.modules.room.controller;


import com.ess.common.dto.ApiResponse;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import com.ess.modules.room.service.InlineEditService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.student.service.SubjectService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/master-data")
@RequiredArgsConstructor
public class MasterDataController {

    private final RoomService roomService;
    private final InlineEditService inlineEditService;
    private final DataValidationScannerService dataValidationScannerService;
    private final LecturerExcelImportService lecturerExcelImportService;
    private final SubjectService subjectService;
    private StudentService studentService;

    @Autowired(required = false)
    public void setStudentService(StudentService studentService) {
        this.studentService = studentService;
    }

    @PostMapping("/rooms/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Integer>> importRoomsExcel(@RequestParam("file") MultipartFile file) {
        int count = roomService.importRoomsExcel(file);
        return ResponseEntity.ok(ApiResponse.ok(count, "Đã import thành công " + count + " phòng thi từ Excel"));
    }

    @PostMapping("/subjects/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ExcelImportResultDTO>> importSubjectsExcel(@RequestParam("file") MultipartFile file) {
        ExcelImportResultDTO result = subjectService.importSubjectsFromExcel(file);
        if (result.getFailedRows() > 0) {
            return ResponseEntity.badRequest().body(ApiResponse.<ExcelImportResultDTO>builder()
                    .success(false)
                    .message("Dữ liệu file Excel không hợp lệ tại " + result.getFailedRows() + " dòng")
                    .data(result)
                    .errors(result.getErrors())
                    .build());
        }
        return ResponseEntity.ok(ApiResponse.ok(result, "Đã import thành công " + result.getImportedRows() + " môn học"));
    }

    @PostMapping("/invigilators/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ExcelImportResultDTO>> importInvigilatorsExcel(@RequestParam("file") MultipartFile file) {
        ExcelImportResultDTO result = lecturerExcelImportService.importLecturersFromExcel(file);
        if (result.getFailedRows() > 0) {
            return ResponseEntity.badRequest().body(ApiResponse.<ExcelImportResultDTO>builder()
                    .success(false)
                    .message("Dữ liệu file Excel không hợp lệ tại " + result.getFailedRows() + " dòng")
                    .data(result)
                    .errors(result.getErrors())
                    .build());
        }
        return ResponseEntity.ok(ApiResponse.ok(result, "Đã import thành công " + result.getImportedRows() + " cán bộ coi thi"));
    }

    @PostMapping("/students/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Integer>> importStudentsExcel(@RequestParam("file") MultipartFile file) {
        if (studentService == null) {
            return ResponseEntity.status(501).body(ApiResponse.<Integer>builder()
                    .success(false)
                    .message("Dịch vụ import sinh viên chưa được cấu hình. Vui lòng sử dụng POST /api/v1/students/import.")
                    .build());
        }
        int count = studentService.importStudentsFromExcel(file);
        return ResponseEntity.ok(ApiResponse.ok(count, "Đã import thành công " + count + " sinh viên từ Excel"));
    }

    @GetMapping("/scan")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<DataScanReportDTO>> scanMasterData() {
        DataScanReportDTO report = inlineEditService.scanMasterData();
        return ResponseEntity.ok(ApiResponse.ok(report, "Đã hoàn tất quét lỗi dữ liệu đầu vào"));
    }

    @PutMapping("/inline-edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<InlineEditResultDTO>> saveInlineEditedData(@RequestBody InlineEditDTO payload) {
        InlineEditResultDTO result = inlineEditService.applyInlineEdit(payload);
        return ResponseEntity.ok(ApiResponse.ok(result, result.getMessage()));
    }

    @PostMapping("/confirm-clean")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ConfirmCleanResponseDTO>> confirmCleanData() {
        ConfirmCleanResponseDTO response = inlineEditService.confirmClean();
        return ResponseEntity.ok(ApiResponse.ok(response, response.getMessage()));
    }

    @PostMapping("/validate-all")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ValidationReportDTO>> validateAllMasterData() {
        ValidationReportDTO report = dataValidationScannerService.validateAll();
        String msg = DataValidationScannerService.describe(report);
        return ResponseEntity.ok(ApiResponse.ok(report, msg));
    }

    @GetMapping("/validation-report")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ValidationReportDTO>> getValidationReport() {
        ValidationReportDTO report = dataValidationScannerService.getLatestValidationReport();
        return ResponseEntity.ok(ApiResponse.ok(report, "Đã tải báo cáo kiểm tra toàn vẹn dữ liệu đầu vào"));
    }
}
