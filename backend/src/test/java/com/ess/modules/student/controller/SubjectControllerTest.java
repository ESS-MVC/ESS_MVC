package com.ess.modules.student.controller;


import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;
import com.ess.modules.student.service.SubjectService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SubjectController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
@DisplayName("[ESS-50] SubjectController Enterprise Unit Tests")
class SubjectControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private SubjectService subjectService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("getAllSubjects_WhenExamOfficer_ShouldReturnHttp200")
    void getAllSubjects_WhenExamOfficer_ShouldReturnHttp200() throws Exception {
        SubjectDTO dto = SubjectDTO.builder()
                .id(1L).subjectCode("IT101").subjectName("CTDL").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(100).isGeneral(false).build();
        when(subjectService.searchSubjects(null, null)).thenReturn(List.of(dto));

        mockMvc.perform(get("/subjects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].subjectCode").value("IT101"));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("createSubject_WhenValidPayload_ShouldReturnHttp201")
    void createSubject_WhenValidPayload_ShouldReturnHttp201() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT202").subjectName("Hệ điều hành").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();
        when(subjectService.createSubject(any(SubjectDTO.class))).thenReturn(request);

        mockMvc.perform(post("/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.subjectCode").value("IT202"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("createSubject_WhenAdminRole_ShouldReturnHttp403")
    void createSubject_WhenAdminRole_ShouldReturnHttp403() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT202").subjectName("Hệ điều hành").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();

        mockMvc.perform(post("/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verify(subjectService, never()).createSubject(any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("createSubject_WhenDurationBelow15OrBlankCode_ShouldReturnHttp400")
    void createSubject_WhenInvalidPayload_ShouldReturnHttp400() throws Exception {
        SubjectDTO invalid = SubjectDTO.builder()
                .subjectCode("").subjectName("").faculty("")
                .examFormat("").specialRoomRequirement("")
                .defaultDuration(10).expectedStudents(-5).build();

        mockMvc.perform(post("/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid))
                        .with(csrf()))
                .andExpect(status().isBadRequest());

        verify(subjectService, never()).createSubject(any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("updateAndDeleteSubject_WhenAuthorized_ShouldReturnHttp200")
    void updateAndDeleteSubject_WhenAuthorized_ShouldReturnHttp200() throws Exception {
        SubjectDTO dto = SubjectDTO.builder()
                .id(1L).subjectCode("IT101").subjectName("CTDL Mới").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(100).build();
        when(subjectService.updateSubject(eq(1L), any(SubjectDTO.class))).thenReturn(dto);

        mockMvc.perform(put("/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subjectName").value("CTDL Mới"));

        mockMvc.perform(delete("/subjects/1").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(subjectService).deleteSubject(1L);
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("importSubjectsExcel_WhenHasFailedRows_ShouldReturnHttp400WithErrorList")
    void importSubjectsExcel_WhenHasFailedRows_ShouldReturnHttp400WithErrorList() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "subjects.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes());
        ExcelImportResultDTO failed = ExcelImportResultDTO.builder()
                .totalRows(1).importedRows(0).failedRows(1)
                .errors(List.of(ErrorDetail.builder().row(2).field("subjectCode").reason("Trùng").build()))
                .build();
        when(subjectService.importSubjectsFromExcel(any())).thenReturn(failed);

        mockMvc.perform(multipart("/subjects/import").file(file).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errors[0].field").value("subjectCode"));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("importSubjectsExcel_WhenAllRowsValid_ShouldReturnHttp200")
    void importSubjectsExcel_WhenAllRowsValid_ShouldReturnHttp200() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "subjects.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes());
        ExcelImportResultDTO ok = ExcelImportResultDTO.builder()
                .totalRows(2).importedRows(2).failedRows(0).errors(List.of()).build();
        when(subjectService.importSubjectsFromExcel(any())).thenReturn(ok);

        mockMvc.perform(multipart("/subjects/import").file(file).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.importedRows").value(2));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("downloadImportTemplate_WhenAuthorized_ShouldReturnXlsxAttachment")
    void downloadImportTemplate_WhenAuthorized_ShouldReturnXlsxAttachment() throws Exception {
        when(subjectService.generateImportTemplate()).thenReturn(new byte[]{1, 2, 3});

        mockMvc.perform(get("/subjects/import/template"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("getAllSubjects_WhenStudentRole_ShouldReturnHttp403")
    void getAllSubjects_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/subjects"))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).getAllSubjects();
    }

    @Test
    @DisplayName("getAllSubjects_WhenUnauthenticated_ShouldReturnHttp401")
    void getAllSubjects_WhenUnauthenticated_ShouldReturnHttp401() throws Exception {
        mockMvc.perform(get("/subjects"))
                .andExpect(status().isUnauthorized());
    }
        @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("getResourceWarnings_WhenAdmin_ShouldReturnHttp200")
    void getResourceWarnings_WhenAdmin_ShouldReturnHttp200() throws Exception {
        SubjectResourceWarningDTO warning = SubjectResourceWarningDTO.builder()
                .subjectId(1L).subjectCode("IT202").subjectName("CSDL")
                .requiredType("COMPUTER_ROOM").expectedStudents(120)
                .availableCapacity(80).shortage(40).build();
        when(subjectService.checkSpecialRoomShortages()).thenReturn(List.of(warning));

        mockMvc.perform(get("/subjects/resource-warnings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].subjectCode").value("IT202"))
                .andExpect(jsonPath("$.data[0].shortage").value(40));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("getResourceWarnings_WhenExamOfficer_ShouldReturnHttp200")
    void getResourceWarnings_WhenExamOfficer_ShouldReturnHttp200() throws Exception {
        when(subjectService.checkSpecialRoomShortages()).thenReturn(List.of());

        mockMvc.perform(get("/subjects/resource-warnings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("getResourceWarnings_WhenStudent_ShouldReturnHttp403")
    void getResourceWarnings_WhenStudent_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/subjects/resource-warnings"))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).checkSpecialRoomShortages();
    }

    @Test
    @WithMockUser(roles = "LECTURER")
    @DisplayName("getResourceWarnings_WhenLecturer_ShouldReturnHttp403")
    void getResourceWarnings_WhenLecturer_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/subjects/resource-warnings"))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).checkSpecialRoomShortages();
    }

    @Test
    @DisplayName("getResourceWarnings_WhenUnauthenticated_ShouldReturnHttp401")
    void getResourceWarnings_WhenUnauthenticated_ShouldReturnHttp401() throws Exception {
        mockMvc.perform(get("/subjects/resource-warnings"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ESS-154: ADMIN được xem danh sách môn học")
    void getAllSubjects_WhenAdmin_ShouldReturnHttp200() throws Exception {
        SubjectDTO dto = SubjectDTO.builder()
                .id(1L).subjectCode("IT101").subjectName("CTDL").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(100).isGeneral(false).build();
        when(subjectService.searchSubjects(null, null)).thenReturn(List.of(dto));

        mockMvc.perform(get("/subjects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].subjectCode").value("IT101"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ESS-154: ADMIN không được tạo môn học (403)")
    void createSubject_WhenAdmin_ShouldReturnHttp403() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT202").subjectName("Hệ điều hành").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();

        mockMvc.perform(post("/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).createSubject(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ESS-154: ADMIN không được sửa/xóa môn học (403)")
    void updateAndDeleteSubject_WhenAdmin_ShouldReturnHttp403() throws Exception {
        SubjectDTO dto = SubjectDTO.builder()
                .id(1L).subjectCode("IT101").subjectName("CTDL Mới").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(100).build();

        mockMvc.perform(put("/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto))
                        .with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/subjects/1").with(csrf()))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).updateSubject(any(), any());
        verify(subjectService, never()).deleteSubject(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ESS-154: ADMIN không được import môn học (403)")
    void importSubjectsExcel_WhenAdmin_ShouldReturnHttp403() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "subjects.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "dummy".getBytes());

        mockMvc.perform(multipart("/subjects/import").file(file).with(csrf()))
                .andExpect(status().isForbidden());
        verify(subjectService, never()).importSubjectsFromExcel(any());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("ESS-155: GET /subjects lọc theo khoa và hình thức thi")
    void getAllSubjects_WithFilters_ShouldPassToService() throws Exception {
        when(subjectService.searchSubjects("CNTT", "THEORY")).thenReturn(List.of());

        mockMvc.perform(get("/subjects").param("faculty", "CNTT").param("examFormat", "THEORY"))
                .andExpect(status().isOk());
        verify(subjectService).searchSubjects("CNTT", "THEORY");
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("ESS-155: GET /subjects trả về trang khi có page/size")
    void getAllSubjects_WithPaging_ShouldReturnPageResponse() throws Exception {
        when(subjectService.searchSubjectsPaged("CNTT", null, 0, 10))
                .thenReturn(com.ess.common.dto.PageResponse.<SubjectDTO>builder()
                        .items(List.of()).page(0).size(10).totalElements(0).totalPages(0).build());

        mockMvc.perform(get("/subjects").param("faculty", "CNTT").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        verify(subjectService).searchSubjectsPaged("CNTT", null, 0, 10);
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("ESS-155: tạo môn trùng mã trả về HTTP 409")
    void createSubject_WhenDuplicateCode_ShouldReturnHttp409() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT202").subjectName("Hệ điều hành").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();
        when(subjectService.createSubject(any(SubjectDTO.class)))
                .thenThrow(new com.ess.common.exception.BusinessException(409, "Mã môn học 'IT202' đã tồn tại trong hệ thống"));

        mockMvc.perform(post("/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("ESS-155: cập nhật sang mã môn trùng môn khác trả về HTTP 409")
    void updateSubject_WhenDuplicateCodeOfAnotherSubject_ShouldReturnHttp409() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT101").subjectName("Trùng mã").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();
        when(subjectService.updateSubject(org.mockito.ArgumentMatchers.eq(2L), any(SubjectDTO.class)))
                .thenThrow(new com.ess.common.exception.BusinessException(409, "Mã môn học 'IT101' đã tồn tại trong hệ thống"));

        mockMvc.perform(put("/subjects/2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("ESS-155: cập nhật giữ nguyên mã của chính môn đó thành công")
    void updateSubject_WhenKeepingOwnCode_ShouldReturnHttp200() throws Exception {
        SubjectDTO request = SubjectDTO.builder()
                .subjectCode("IT101").subjectName("CTDL mới").faculty("CNTT")
                .examFormat("THEORY").specialRoomRequirement("NONE")
                .defaultDuration(90).expectedStudents(80).isGeneral(false).build();
        when(subjectService.updateSubject(org.mockito.ArgumentMatchers.eq(1L), any(SubjectDTO.class)))
                .thenReturn(request);

        mockMvc.perform(put("/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request))
                        .with(csrf()))
                .andExpect(status().isOk());
    }
}
