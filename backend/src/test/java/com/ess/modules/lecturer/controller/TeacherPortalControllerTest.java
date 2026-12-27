package com.ess.modules.lecturer.controller;

import com.ess.modules.lecturer.service.TeacherDutyFilter;
import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.service.TeacherPortalService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(TeacherPortalController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
class TeacherPortalControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TeacherPortalService teacherPortalService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(username = "GV001", roles = "TEACHER")
    @DisplayName("[ESS-54] GET /invigilators/my-summary trả về 200 OK cho giảng viên")
    void getMySummary_WhenTeacher_ShouldReturnHttp200() throws Exception {
        when(teacherPortalService.getMySummary("GV001")).thenReturn(
                TeacherPortalSummaryDTO.builder()
                        .teacherId(1L)
                        .teacherCode("GV001")
                        .maxDutySlots(8)
                        .assignedDutiesCount(3)
                        .build()
        );

        mockMvc.perform(get("/invigilators/my-summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.assignedDutiesCount").value(3));
    }

    @Test
    @WithMockUser(username = "GV001", roles = "TEACHER")
    @DisplayName("[ESS-54] GET /invigilators/my-duties & /export trả về 200 OK và file .xlsx")
    void getMyDutiesAndExport_WhenTeacher_ShouldReturnHttp200() throws Exception {
        when(teacherPortalService.getMyDuties(eq("GV001"), any(TeacherDutyFilter.class)))
                .thenReturn(List.of(
                        TeacherDutyDTO.builder().sessionId(88L).subjectCode("IT202").roomCode("B103").build()
                ));
        when(teacherPortalService.exportMyDutiesExcel(eq("GV001"), any(TeacherDutyFilter.class)))
                .thenReturn(new byte[]{1, 2, 3});

        mockMvc.perform(get("/invigilators/my-duties"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].subjectCode").value("IT202"));

        mockMvc.perform(get("/invigilators/my-duties/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @Test
    @WithMockUser(username = "GV001", roles = "TEACHER")
    @DisplayName("[ESS-54] GET my-duties truyền bộ lọc mở rộng và xuất PDF/ICS")
    void getMyDutiesWithFiltersAndExportPdfIcs_ShouldReturnHttp200() throws Exception {
        TeacherDutyFilter expectedFilter = TeacherDutyFilter.of(
                "WEEK", "2026-12-20", "HK1-2026-2027", 7L, 2, "IT202", "B103", "Công nghệ Thông tin");
        when(teacherPortalService.getMyDuties("GV001", expectedFilter)).thenReturn(List.of(
                TeacherDutyDTO.builder().sessionId(88L).subjectCode("IT202").studentCount(42).build()
        ));
        when(teacherPortalService.exportMyDutiesPdf("GV001", expectedFilter)).thenReturn(new byte[]{9, 9});
        byte[] ics = ("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:ess-duty-88@ess.local\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(teacherPortalService.exportMyDutiesIcs("GV001", expectedFilter)).thenReturn(ics);

        mockMvc.perform(get("/invigilators/my-duties")
                        .param("range", "WEEK")
                        .param("date", "2026-12-20")
                        .param("academicTerm", "HK1-2026-2027")
                        .param("examScheduleId", "7")
                        .param("timeSlot", "2")
                        .param("subjectCode", "IT202")
                        .param("roomCode", "B103")
                        .param("faculty", "Công nghệ Thông tin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].studentCount").value(42));

        mockMvc.perform(get("/invigilators/my-duties/export-pdf")
                        .param("range", "WEEK")
                        .param("date", "2026-12-20")
                        .param("academicTerm", "HK1-2026-2027")
                        .param("examScheduleId", "7")
                        .param("timeSlot", "2")
                        .param("subjectCode", "IT202")
                        .param("roomCode", "B103")
                        .param("faculty", "Công nghệ Thông tin"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("lich-coi-thi-ca-nhan-GV001.pdf")));

        mockMvc.perform(get("/invigilators/my-duties/export-ics")
                        .param("range", "WEEK")
                        .param("date", "2026-12-20")
                        .param("academicTerm", "HK1-2026-2027")
                        .param("examScheduleId", "7")
                        .param("timeSlot", "2")
                        .param("subjectCode", "IT202")
                        .param("roomCode", "B103")
                        .param("faculty", "Công nghệ Thông tin"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        org.hamcrest.Matchers.containsString("text/calendar")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("BEGIN:VCALENDAR")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("BEGIN:VEVENT")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("END:VEVENT")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("END:VCALENDAR")));
    }

    @Test
    @WithMockUser(username = "22110001", roles = "STUDENT")
    @DisplayName("[ESS-54] Sinh viên gọi GET /invigilators/my-duties -> Bị từ chối HTTP 403 Forbidden")
    void getMyDuties_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/invigilators/my-duties"))
                .andExpect(status().isForbidden());

        verify(teacherPortalService, never())
                .getMyDuties(eq("22110001"), any(TeacherDutyFilter.class));
    }

    @Test
    @DisplayName("[ESS-54] Chua dang nhap goi GET /invigilators/my-summary -> Tra ve HTTP 401 Unauthorized")
    void getMySummary_WhenUnauthenticated_ShouldReturnHttp401() throws Exception {
        mockMvc.perform(get("/invigilators/my-summary"))
                .andExpect(status().isUnauthorized());
    }

}
