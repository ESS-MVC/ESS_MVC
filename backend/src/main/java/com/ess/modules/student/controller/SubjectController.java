package com.ess.modules.student.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;
import com.ess.modules.student.service.SubjectService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping("/subjects")
@RequiredArgsConstructor
public class SubjectController {

    private static final int DEFAULT_PAGE_SIZE = 20;

    private final SubjectService subjectService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Object>> getAllSubjects(
            @RequestParam(required = false) String faculty,
            @RequestParam(required = false) String examFormat,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        if (page == null && size == null) {
            return ResponseEntity.ok(ApiResponse.<Object>ok(
                    subjectService.searchSubjects(faculty, examFormat),
                    "Lấy danh sách môn học thành công"));
        }
        return ResponseEntity.ok(ApiResponse.<Object>ok(
                subjectService.searchSubjectsPaged(faculty, examFormat,
                        page != null ? page : 0,
                        size != null ? size : DEFAULT_PAGE_SIZE),
                "Lấy danh sách môn học thành công"));
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<SubjectDTO>> createSubject(@Valid @RequestBody SubjectDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(subjectService.createSubject(dto), "Thêm mới môn học thành công"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<SubjectDTO>> updateSubject(
            @PathVariable Long id,
            @Valid @RequestBody SubjectDTO dto) {
        return ResponseEntity.ok(ApiResponse.ok(subjectService.updateSubject(id, dto), "Cập nhật môn học thành công"));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Void>> deleteSubject(@PathVariable Long id) {
        subjectService.deleteSubject(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Xóa môn học thành công"));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<ExcelImportResultDTO>> importSubjectsExcel(
            @RequestParam("file") MultipartFile file) {
        ExcelImportResultDTO result = subjectService.importSubjectsFromExcel(file);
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
                "Đã import thành công " + result.getImportedRows() + " môn học"));
    }

    @GetMapping("/import/template")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<byte[]> downloadImportTemplate(
            @RequestParam(defaultValue = "false") boolean includeResponsibleDepartment) {
        byte[] bytes = includeResponsibleDepartment
                ? subjectService.generateImportTemplate(true) : subjectService.generateImportTemplate();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("danh_sach_mon_hoc_mau_QNU.xlsx")
                .build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    public ResponseEntity<byte[]> downloadImportTemplate() {
        return downloadImportTemplate(false);
    }

    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<byte[]> exportSubjectsExcel(@RequestParam(required = false) String faculty,
                                                      @RequestParam(required = false) String examFormat,
                                                      @RequestParam(defaultValue = "false") boolean includeResponsibleDepartment) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("danh_sach_mon_hoc.xlsx").build().toString())
                .body(includeResponsibleDepartment ? subjectService.exportSubjectsExcel(faculty, examFormat, true)
                        : subjectService.exportSubjectsExcel(faculty, examFormat));
    }

    public ResponseEntity<byte[]> exportSubjectsExcel(String faculty, String examFormat) {
        return exportSubjectsExcel(faculty, examFormat, false);
    }

    @GetMapping("/resource-warnings")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<List<SubjectResourceWarningDTO>>> getResourceWarnings() {
        return ResponseEntity.ok(ApiResponse.ok(
                subjectService.checkSpecialRoomShortages(),
                "Kiểm tra sức chứa phòng đặc thù thành công"));
    }
}
