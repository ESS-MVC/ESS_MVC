package com.ess.modules.lecturer.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.lecturer.dto.FacultyDTO;
import com.ess.modules.lecturer.service.FacultyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Danh mục Khoa dùng chung cho frontend, nhập Excel và các quy tắc HC-06/HC-07.
 * Nguồn dữ liệu duy nhất là bảng faculties (V23), không hardcode danh sách ở client.
 */
@RestController
@RequestMapping("/faculties")
@RequiredArgsConstructor
public class FacultyController {

    private final FacultyService facultyService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<List<FacultyDTO>>> getFaculties() {
        List<FacultyDTO> faculties = facultyService.getFaculties();
        return ResponseEntity.ok(ApiResponse.ok(faculties, "Lấy danh mục khoa thành công"));
    }

}
