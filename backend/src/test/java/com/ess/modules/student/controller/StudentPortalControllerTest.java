package com.ess.modules.student.controller;

import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.service.StudentPortalService;
import org.junit.jupiter.api.DisplayName;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(StudentPortalController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
class StudentPortalControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StudentPortalService studentPortalService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53] GET /student/exams trả về 200 OK với lịch thi của đúng MSSV đang đăng nhập")
    void getMyExams_WhenStudent_ShouldReturnHttp200() throws Exception {
        StudentPersonalExamDTO exam = StudentPersonalExamDTO.builder()
                .sessionId(1L)
                .subjectCode("IT101")
                .subjectName("Cấu trúc dữ liệu")
                .sbd("SBD01")
                .roomCode("A201")
                .building("Tòa A")
                .examDate("2026-12-20")
                .timeSlot(1)
                .timeRange("07:00 – 08:30")
                .status("PUBLISHED")
                .build();

        when(studentPortalService.getMyExamSchedule("22110001")).thenReturn(List.of(exam));

        mockMvc.perform(get("/student/exams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].sbd").value("SBD01"))
                .andExpect(jsonPath("$.data[0].subjectCode").value("IT101"));

        verify(studentPortalService).getMyExamSchedule("22110001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53] GET /student/exams/export trả về file .xlsx với đúng Content-Type")
    void exportMyExamsExcel_WhenStudent_ShouldReturnXlsxAttachment() throws Exception {
        when(studentPortalService.exportMyExamScheduleExcel("22110001")).thenReturn(new byte[]{1, 2, 3});

        mockMvc.perform(get("/student/exams/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"lich-thi-ca-nhan-22110001.xlsx\""));

        verify(studentPortalService).exportMyExamScheduleExcel("22110001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53] GET /student/profile trả về 200 OK kèm hồ sơ sinh viên")
    void getMyProfile_WhenStudent_ShouldReturnHttp200() throws Exception {
        StudentProfileDTO profile = StudentProfileDTO.builder()
                .mssv("22110001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT")
                .totalSubjects(3)
                .scheduledSubjects(2)
                .registrations(List.of())
                .build();

        when(studentPortalService.getMyProfile("22110001")).thenReturn(profile);

        mockMvc.perform(get("/student/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.mssv").value("22110001"))
                .andExpect(jsonPath("$.data.totalSubjects").value(3));

        verify(studentPortalService).getMyProfile("22110001");
    }

    @Test
    @WithMockUser(username = "GV001", roles = "TEACHER")
    @DisplayName("[ESS-53] Giảng viên gọi GET /student/exams -> Bị từ chối HTTP 403 Forbidden")
    void getMyExams_WhenTeacherRole_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/student/exams"))
                .andExpect(status().isForbidden());

        verify(studentPortalService, never()).getMyExamSchedule("GV001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[PBI-05.1] Sinh viên tra cứu lịch thi bằng đúng MSSV của mình -> HTTP 200")
    void lookupByMssv_WhenStudentLooksUpOwnMssv_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("22110001")).thenReturn(List.of());

        mockMvc.perform(get("/student/exams/lookup/22110001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(studentPortalService).lookupExamScheduleByMssv("22110001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[PBI-05.1] Sinh viên tra cứu MSSV của người khác -> HTTP 403, không gọi service")
    void lookupByMssv_WhenStudentLooksUpOtherMssv_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/student/exams/lookup/22110002"))
                .andExpect(status().isForbidden());

        verify(studentPortalService, never()).lookupExamScheduleByMssv("22110002");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[PBI-05.1] Sinh viên xuất PDF lịch thi của mình (không truyền MSSV) -> HTTP 200")
    void exportMyExamsPdf_WhenStudentExportsOwnSchedule_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.exportMyExamSchedulePdf("22110001")).thenReturn(new byte[]{1, 2, 3});

        mockMvc.perform(get("/student/exams/export-pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"lich-thi-ca-nhan-22110001.pdf\""));

        verify(studentPortalService).exportMyExamSchedulePdf("22110001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[PBI-05.1] Sinh viên xuất PDF với đúng MSSV của mình -> HTTP 200")
    void exportMyExamsPdf_WhenStudentPassesOwnMssv_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.exportMyExamSchedulePdf("22110001")).thenReturn(new byte[]{1, 2, 3});

        mockMvc.perform(get("/student/exams/export-pdf").param("mssv", "22110001"))
                .andExpect(status().isOk());

        verify(studentPortalService).exportMyExamSchedulePdf("22110001");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[PBI-05.1] Sinh viên xuất PDF cho MSSV của người khác -> HTTP 403, không gọi service")
    void exportMyExamsPdf_WhenStudentPassesOtherMssv_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/student/exams/export-pdf").param("mssv", "22110002"))
                .andExpect(status().isForbidden());

        verify(studentPortalService, never()).exportMyExamSchedulePdf("22110002");
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53] GET /student/exams nhận bộ lọc và trả Cache-Control buộc revalidate (không max-age=900)")
    void getMyExams_WithFilters_ShouldPassFiltersAndReturnCacheHeader() throws Exception {
        when(studentPortalService.getMyExamSchedule(
                "22110001", "HK1 2026-2027", "B01", "2026-12-20", 1, "IT101", "A201", "CNTT"))
                .thenReturn(List.of());

        mockMvc.perform(get("/student/exams")
                        .param("semester", "HK1 2026-2027")
                        .param("batch", "B01")
                        .param("date", "2026-12-20")
                        .param("slot", "1")
                        .param("subject", "IT101")
                        .param("room", "A201")
                        .param("faculty", "CNTT"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("max-age=900"))))
                .andExpect(jsonPath("$.message").value("Sinh viên chưa có lịch thi được công bố"));
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53] sinh viên tồn tại nhưng chưa có lịch công bố nhận 200 kèm thông báo rõ ràng")
    void lookupByMssv_WhenStudentHasNoPublishedSchedule_ShouldReturnEmptyWithMessage() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("22110001")).thenReturn(List.of());

        mockMvc.perform(get("/student/exams/lookup/22110001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.message").value("Sinh viên chưa có lịch thi được công bố"));
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    @DisplayName("[ESS-53] tra cứu MSSV không tồn tại trả 404, phân biệt với sinh viên chưa có lịch")
    void lookupByMssv_WhenMssvDoesNotExist_ShouldReturnHttp404() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("99999999"))
                .thenThrow(new com.ess.common.exception.ResourceNotFoundException("Không tìm thấy sinh viên với MSSV: 99999999"));

        mockMvc.perform(get("/student/exams/lookup/99999999"))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-53/NFR-S04] không trả danh sách ứng viên cùng phòng hoặc MSSV người khác")
    void getMyExams_ShouldNotReturnOtherStudentsInSameRoom() throws Exception {
        StudentPersonalExamDTO exam = StudentPersonalExamDTO.builder()
                .sessionId(1L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu")
                .sbd("SBD01").roomCode("A201").examDate("2026-12-20").timeSlot(1)
                .timeRange("07:00 – 08:30").status("PUBLISHED").durationMinutes(90)
                .examBatchCode("HK1 2026-2027").build();
        when(studentPortalService.getMyExamSchedule("22110001")).thenReturn(List.of(exam));

        mockMvc.perform(get("/student/exams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].durationMinutes").value(90))
                .andExpect(jsonPath("$.data[0].examBatchCode").value("HK1 2026-2027"))
                .andExpect(jsonPath("$.data[0].candidates").doesNotExist())
                .andExpect(jsonPath("$.data[0].otherStudents").doesNotExist())
                .andExpect(jsonPath("$.data[0].mssv").doesNotExist());
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    @DisplayName("[ESS-53] ADMIN xuất PDF với MSSV không hợp lệ -> HTTP 400")
    void exportMyExamsPdf_WhenMssvIsInvalid_ShouldReturnBadRequest() throws Exception {
        mockMvc.perform(get("/student/exams/export-pdf").param("mssv", "bad\"mssv"))
                .andExpect(status().isBadRequest());

        verify(studentPortalService, never()).exportMyExamSchedulePdf("bad\"mssv");
    }
}
