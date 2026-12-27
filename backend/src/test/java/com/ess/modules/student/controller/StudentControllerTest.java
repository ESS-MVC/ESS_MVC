package com.ess.modules.student.controller;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.student.dto.FlagDetectionSummaryResponse;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(StudentController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
class StudentControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private StudentService studentService;

    @MockitoBean
    private StudentFlagDetectionService flagDetectionService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-38] Controller: Import file thành công -> Trả về HTTP 200 OK với ApiResponse")
    void importStudents_WhenValid_ShouldReturnHttp200() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy content".getBytes()
        );

        StudentImportResultResponse serviceResult = StudentImportResultResponse.builder()
                .totalRows(2)
                .importedRows(2)
                .failedRows(0)
                .errors(List.of())
                .build();

        when(studentService.importStudentsFromExcel(any(), eq("2024.1"))).thenReturn(serviceResult);

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Import danh sách sinh viên thành công"))
                .andExpect(jsonPath("$.data.importedRows").value(2))
                .andExpect(jsonPath("$.data.failedRows").value(0));

        verify(studentService).importStudentsFromExcel(any(), eq("2024.1"));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-38] Controller: Import file có lỗi dòng -> Trả về HTTP 400 Bad Request kèm mảng errors")
    void importStudents_WhenHasErrors_ShouldReturnHttp400() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "invalid.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy content".getBytes()
        );

        ErrorDetail error = ErrorDetail.builder()
                .row(2)
                .field("studentCode")
                .rejectedValue("123")
                .reason("Mã sinh viên không hợp lệ")
                .build();

        StudentImportResultResponse serviceResult = StudentImportResultResponse.builder()
                .totalRows(1)
                .importedRows(0)
                .failedRows(1)
                .errors(List.of(error))
                .build();

        when(studentService.importStudentsFromExcel(any(), eq("2024.1"))).thenReturn(serviceResult);

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.failedRows").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("studentCode"));
    }

    @Test
    @DisplayName("[ESS-38] Controller: Chưa đăng nhập -> Trả về HTTP 401 Unauthorized")
    void importStudents_WhenUnauthenticated_ShouldReturnUnauthorized() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes()
        );

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("[ESS-38] Controller: Không có quyền EXAM_OFFICER -> Trả về HTTP 403 Forbidden")
    void importStudents_WhenWrongRole_ShouldReturnForbidden() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes()
        );

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-59] Controller: Kích hoạt nhận diện cờ -> Trả về HTTP 200 OK kèm FlagDetectionSummaryResponse")
    void detectFlags_WhenAuthorized_ShouldReturnHttp200() throws Exception {
        FlagDetectionSummaryResponse summary = FlagDetectionSummaryResponse.builder()
                .semesterId("2024.1")
                .totalProcessed(10)
                .regularCount(7)
                .retakeCount(2)
                .advancedCount(1)
                .compositeCount(0)
                .message("Nhận diện và gắn cờ thành công")
                .build();

        when(flagDetectionService.detectAndFlagEnrollments("2024.1")).thenReturn(summary);

        mockMvc.perform(post("/students/detect-flags")
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalProcessed").value(10))
                .andExpect(jsonPath("$.data.retakeCount").value(2));

        verify(flagDetectionService).detectAndFlagEnrollments("2024.1");
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-59] Controller: Lấy danh sách special cases -> Trả về HTTP 200 OK kèm phân trang PageResponse")
    void getSpecialCases_WhenAuthorized_ShouldReturnHttp200WithPage() throws Exception {
        StudentEnrollmentResponse item = StudentEnrollmentResponse.builder()
                .id(1L)
                .studentCode("440001")
                .enrollmentType(EnrollmentType.RETAKE)
                .flagReason("Sinh viên K44 học lại môn K45")
                .build();

        PageResponse<StudentEnrollmentResponse> pageResponse = PageResponse.<StudentEnrollmentResponse>builder()
                .items(List.of(item))
                .page(0)
                .size(20)
                .totalElements(1)
                .totalPages(1)
                .build();

        when(flagDetectionService.getSpecialCases(eq("2024.1"), eq(EnrollmentType.RETAKE), any()))
                .thenReturn(pageResponse);

        mockMvc.perform(get("/students/special-cases")
                        .param("semesterId", "2024.1")
                        .param("type", "RETAKE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].studentCode").value("440001"))
                .andExpect(jsonPath("$.data.items[0].enrollmentType").value("RETAKE"));

        verify(flagDetectionService).getSpecialCases(eq("2024.1"), eq(EnrollmentType.RETAKE), any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-59] Controller: Điều chỉnh tay cờ -> Trả về HTTP 200 OK kèm StudentEnrollmentResponse")
    void overrideFlag_WhenAuthorized_ShouldReturnHttp200() throws Exception {
        OverrideFlagRequest request = OverrideFlagRequest.builder()
                .enrollmentType(EnrollmentType.COMPOSITE)
                .reason("Điều chỉnh tay cờ học ghép")
                .build();

        StudentEnrollmentResponse item = StudentEnrollmentResponse.builder()
                .id(1L)
                .studentCode("450001")
                .enrollmentType(EnrollmentType.COMPOSITE)
                .flagReason("Điều chỉnh tay cờ học ghép")
                .isManuallyOverridden(true)
                .build();

        when(flagDetectionService.overrideFlag(eq(1L), any(OverrideFlagRequest.class))).thenReturn(item);

        mockMvc.perform(put("/students/enrollments/1/flag")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enrollmentType").value("COMPOSITE"))
                .andExpect(jsonPath("$.data.isManuallyOverridden").value(true));

        verify(flagDetectionService).overrideFlag(eq(1L), any(OverrideFlagRequest.class));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-88] Controller: Lấy danh sách đăng ký sinh viên -> Trả về HTTP 200 OK và giữ nguyên khóa JSON isRetake/isAccelerated/isCrossEnrolled")
    void getAllStudents_WhenAuthenticated_ShouldReturnHttp200WithIsPrefixedJsonFields() throws Exception {
        StudentDTO student = StudentDTO.builder()
                .id(1L)
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .isRetake(true)
                .isAccelerated(false)
                .isCrossEnrolled(true)
                .build();

        when(studentService.getAllRegistrations()).thenReturn(List.of(student));

        mockMvc.perform(get("/students"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].mssv").value("4651050001"))
                .andExpect(jsonPath("$.data[0].isRetake").value(true))
                .andExpect(jsonPath("$.data[0].isAccelerated").value(false))
                .andExpect(jsonPath("$.data[0].isCrossEnrolled").value(true));

        verify(studentService).getAllRegistrations();
    }

    @Test
    @WithMockUser(username = "4651050001", roles = "STUDENT")
    @DisplayName("[NFR-S02] Controller: Sinh viên gọi GET /students -> Bị từ chối HTTP 403 Forbidden")
    void getAllStudents_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/students"))
                .andExpect(status().isForbidden());

        verify(studentService, never()).getAllRegistrations();
    }

    @Test
    @WithMockUser(username = "4651050001", roles = "STUDENT")
    @DisplayName("[NFR-S04] Controller: Sinh viên tra cứu đúng MSSV của mình -> Trả về HTTP 200 OK")
    void getByMssv_WhenStudentRequestsOwnMssv_ShouldReturnHttp200() throws Exception {
        StudentDTO dto = StudentDTO.builder().id(1L).mssv("4651050001").fullName("Võ Thành Đạt").build();
        when(studentService.getRegistrationsByMssv("4651050001")).thenReturn(List.of(dto));

        mockMvc.perform(get("/students/4651050001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].mssv").value("4651050001"));

        verify(studentService).getRegistrationsByMssv("4651050001");
    }

    @Test
    @WithMockUser(username = "4651050001", roles = "STUDENT")
    @DisplayName("[NFR-S04] Controller: Sinh viên tra cứu MSSV của người khác -> Bị từ chối HTTP 403 Forbidden")
    void getByMssv_WhenStudentRequestsOtherMssv_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/students/4651059999"))
                .andExpect(status().isForbidden());

        verify(studentService, never()).getRegistrationsByMssv(any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[NFR-S02] Controller: Cán bộ khảo thí tra cứu MSSV bất kỳ -> Trả về HTTP 200 OK")
    void getByMssv_WhenExamOfficerRequestsAnyMssv_ShouldReturnHttp200() throws Exception {
        StudentDTO dto = StudentDTO.builder().id(2L).mssv("4651059999").fullName("Trần Thị B").build();
        when(studentService.getRegistrationsByMssv("4651059999")).thenReturn(List.of(dto));

        mockMvc.perform(get("/students/4651059999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].mssv").value("4651059999"));

        verify(studentService).getRegistrationsByMssv("4651059999");
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-88] Controller: Import nhanh không có semesterId -> Route đúng về legacy endpoint")
    void importStudentsExcel_WithoutSemesterId_ShouldReturnHttp200() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes()
        );

        when(studentService.importStudentsFromExcel(any())).thenReturn(5);

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value(5));

        verify(studentService).importStudentsFromExcel(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("[ESS-88] ADMIN không được import nhanh khi thiếu semesterId")
    void importStudentsExcel_WithoutSemesterId_WhenAdmin_ShouldReturnForbidden() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes()
        );

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verify(studentService, never()).importStudentsFromExcel(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("[ESS-38] ADMIN không được import sinh viên dù có semesterId")
    void importStudents_WhenAdmin_ShouldReturnForbidden() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes()
        );

        mockMvc.perform(multipart("/students/import")
                        .file(file)
                        .param("semesterId", "2024.1")
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verify(studentService, never()).importStudentsFromExcel(any(), any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-50] Controller: Cập nhật thông tin sinh viên dự thi -> Trả về HTTP 200 OK")
    void updateStudentRegistration_WhenAuthorized_ShouldReturnHttp200() throws Exception {
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46B CNTT")
                .major("Công nghệ Thông tin")
                .subjectCode("1050273")
                .sbd("SBD-01")
                .seatNumber(1)
                .enrollmentType(EnrollmentType.RETAKE)
                .build();

        StudentDTO updated = StudentDTO.builder()
                .id(1L)
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46B CNTT")
                .isRetake(true)
                .build();

        when(studentService.updateRegistration(eq(1L), any(UpdateStudentRegistrationRequest.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/students/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.classGroup").value("K46B CNTT"))
                .andExpect(jsonPath("$.data.isRetake").value(true));

        verify(studentService).updateRegistration(eq(1L), any(UpdateStudentRegistrationRequest.class));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("[ESS-50] Controller: Sinh viên gọi PUT /students/{id} -> Bị từ chối HTTP 403 Forbidden")
    void updateStudentRegistration_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .build();

        mockMvc.perform(put("/students/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verify(studentService, never()).updateRegistration(any(), any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("[ESS-50] Controller: PUT /students/{id} voi fullName trong hoac seatNumber am -> Tra ve HTTP 400 Bad Request")
    void updateStudentRegistration_WhenInvalidPayload_ShouldReturnHttp400() throws Exception {
        UpdateStudentRegistrationRequest invalid = UpdateStudentRegistrationRequest.builder()
                .mssv("")
                .fullName("   ")
                .seatNumber(-1)
                .build();

        mockMvc.perform(put("/students/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid))
                        .with(csrf()))
                .andExpect(status().isBadRequest());

        verify(studentService, never()).updateRegistration(any(), any());
    }

    @Test
    @WithMockUser(roles = "TEACHER")
    @DisplayName("[ESS-50] Controller: Giang vien goi PUT /students/{id} -> Bi tu choi HTTP 403 Forbidden")
    void updateStudentRegistration_WhenTeacherRole_ShouldReturnHttp403() throws Exception {
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .build();

        mockMvc.perform(put("/students/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verify(studentService, never()).updateRegistration(any(), any());
    }
}
