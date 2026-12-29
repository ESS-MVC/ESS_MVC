package com.ess.modules.student.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.service.StudentPortalService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.StudentPortalMvcController;
import com.ess.mvc.portal.PortalMvcErrors;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(StudentPortalControllerTest.Config.class)
@WebAppConfiguration
class StudentPortalControllerTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, StudentPortalMvcController.class, PortalMvcErrors.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean StudentPortalService students() { return mock(StudentPortalService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired StudentPortalService studentPortalService;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions,studentPortalService);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    private MockHttpSession session(String user,String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(user,"ROLE_"+role)));
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute(MvcSessionAuthenticationFilter.class.getName()+".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }
    private MockHttpSession student() { return session("22110001","STUDENT"); }

    @SuppressWarnings("unchecked")
    private List<StudentPersonalExamDTO> exams(MvcResult result) {
        return (List<StudentPersonalExamDTO>) result.getModelAndView().getModel().get("exams");
    }
    private void assertEmptyMessage(MvcResult result) throws Exception {
        assertThat(exams(result)).isEmpty();
        // Render the actual production empty-state fragment from the selected view, not a duplicate string.
        try (var file=getClass().getResourceAsStream("/templates/mvc/portal/student-exams.html")) {
            assertThat(file).isNotNull();
            String template=new String(file.readAllBytes(),StandardCharsets.UTF_8);
            int condition=template.indexOf("#lists.isEmpty(exams)");
            assertThat(condition).isGreaterThanOrEqualTo(0);
            int start=template.lastIndexOf("<p",condition);
            assertThat(start).isGreaterThanOrEqualTo(0);
            int end=template.indexOf("</p>",start);
            assertThat(end).isGreaterThan(start);
            var resolver=new StringTemplateResolver();
            resolver.setTemplateMode(TemplateMode.HTML);
            resolver.setCacheable(false);
            var engine=new SpringTemplateEngine();
            engine.setTemplateResolver(resolver);
            var renderContext=new Context(Locale.forLanguageTag("vi"));
            renderContext.setVariable("exams",exams(result));
            assertThat(engine.process(template.substring(start,end+4),renderContext))
                    .contains("Không có ca thi đã công bố phù hợp.");
        }
    }

    @Test
    @DisplayName("[ESS-53] MVC trả lịch của đúng sinh viên đã đăng nhập")
    void getMyExams_WhenStudent_ShouldReturnHttp200() throws Exception {
        var exam=StudentPersonalExamDTO.builder().sessionId(1L).subjectCode("IT101")
                .subjectName("Cấu trúc dữ liệu").sbd("SBD01").roomCode("A201").building("Tòa A")
                .examDate("2026-12-20").timeSlot(1).timeRange("07:00 – 08:30").status("PUBLISHED").build();
        when(studentPortalService.getMyExamSchedule("22110001",null,null,null,null,null,null,null)).thenReturn(List.of(exam));
        var result=mvc.perform(get("/mvc/student").session(student())).andExpect(status().isOk())
                .andExpect(view().name("mvc/portal/student-exams"))
                .andExpect(model().attribute("studentCode","22110001")).andReturn();
        assertThat(exams(result)).hasSize(1);
        assertThat(exams(result).get(0).getSbd()).isEqualTo("SBD01");
        assertThat(exams(result).get(0).getSubjectCode()).isEqualTo("IT101");
        verify(studentPortalService).getMyExamSchedule("22110001",null,null,null,null,null,null,null);
    }

    @Test
    void exportMyExamsExcel_WhenStudent_ShouldReturnXlsxAttachment() throws Exception {
        when(studentPortalService.exportMyExamScheduleExcel("22110001")).thenReturn(new byte[]{1,2,3});
        mvc.perform(get("/mvc/student/export.xlsx").session(student()))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1,2,3}))
                .andExpect(header().string("Content-Type","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",org.springframework.http.ContentDisposition.attachment().filename("lich-thi-ca-nhan-22110001.xlsx").build().toString()));
        verify(studentPortalService).exportMyExamScheduleExcel("22110001");
    }

    @Test
    void getMyProfile_WhenStudent_ShouldReturnHttp200() throws Exception {
        var profile=StudentProfileDTO.builder().mssv("22110001").fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT").totalSubjects(3).scheduledSubjects(2).registrations(List.of()).build();
        when(studentPortalService.getMyProfile("22110001")).thenReturn(profile);
        var result=mvc.perform(get("/mvc/student/profile").session(student())).andExpect(status().isOk())
                .andExpect(view().name("mvc/portal/student-profile")).andReturn();
        var actual=(StudentProfileDTO)result.getModelAndView().getModel().get("profile");
        assertThat(actual.getMssv()).isEqualTo("22110001");
        assertThat(actual.getTotalSubjects()).isEqualTo(3);
        verify(studentPortalService).getMyProfile("22110001");
    }

    @Test
    void getMyExams_WhenTeacherRole_ShouldReturnHttp403() throws Exception {
        mvc.perform(get("/mvc/student").session(session("GV001","TEACHER"))).andExpect(status().isForbidden());
        verifyNoInteractions(studentPortalService);
    }

    @Test
    void lookupByMssv_WhenStudentLooksUpOwnMssv_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("22110001")).thenReturn(List.of());
        mvc.perform(get("/mvc/student/lookup").session(student()).param("mssv","22110001"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/student-exams"))
                .andExpect(model().attribute("lookup",true));
        verify(studentPortalService).lookupExamScheduleByMssv("22110001");
    }

    @Test
    void lookupByMssv_WhenStudentLooksUpOtherMssv_ShouldReturnHttp403() throws Exception {
        mvc.perform(get("/mvc/student/lookup").session(student()).param("mssv","22110002"))
                .andExpect(status().isForbidden());
        verify(studentPortalService,never()).lookupExamScheduleByMssv("22110002");
    }

    @Test
    void exportMyExamsPdf_WhenStudentExportsOwnSchedule_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.exportMyExamSchedulePdf("22110001")).thenReturn(new byte[]{1,2,3});
        mvc.perform(get("/mvc/student/export.pdf").session(student()))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1,2,3}))
                .andExpect(header().string("Content-Type","application/pdf"))
                .andExpect(header().string("Content-Disposition",org.springframework.http.ContentDisposition.attachment().filename("lich-thi-ca-nhan-22110001.pdf").build().toString()));
        verify(studentPortalService).exportMyExamSchedulePdf("22110001");
    }

    @Test
    void exportMyExamsPdf_WhenStudentPassesOwnMssv_ShouldReturnHttp200() throws Exception {
        when(studentPortalService.exportMyExamSchedulePdf("22110001")).thenReturn(new byte[]{1,2,3});
        mvc.perform(get("/mvc/student/export.pdf").session(student()).param("mssv","22110001"))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1,2,3}));
        verify(studentPortalService).exportMyExamSchedulePdf("22110001");
    }

    @Test
    void exportMyExamsPdf_WhenStudentPassesOtherMssv_ShouldReturnHttp403() throws Exception {
        mvc.perform(get("/mvc/student/export.pdf").session(student()).param("mssv","22110002"))
                .andExpect(status().isForbidden());
        verify(studentPortalService,never()).exportMyExamSchedulePdf("22110002");
    }

    @Test
    void getMyExams_WithFilters_ShouldPassFiltersAndReturnCacheHeader() throws Exception {
        when(studentPortalService.getMyExamSchedule("22110001","HK1 2026-2027","B01","2026-12-20",1,"IT101","A201","CNTT"))
                .thenReturn(List.of());
        var result=mvc.perform(get("/mvc/student").session(student()).param("semester","HK1 2026-2027")
                        .param("batch","B01").param("date","2026-12-20").param("slot","1")
                        .param("subject","IT101").param("room","A201").param("faculty","CNTT"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/student-exams"))
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("max-age=900"))))
                .andReturn();
        verify(studentPortalService).getMyExamSchedule("22110001","HK1 2026-2027","B01","2026-12-20",1,"IT101","A201","CNTT");
        assertEmptyMessage(result);
    }

    @Test
    void lookupByMssv_WhenStudentHasNoPublishedSchedule_ShouldReturnEmptyWithMessage() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("22110001")).thenReturn(List.of());
        var result=mvc.perform(get("/mvc/student/lookup").session(student()).param("mssv","22110001"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/student-exams")).andReturn();
        assertEmptyMessage(result);
    }

    @Test
    void lookupByMssv_WhenMssvDoesNotExist_ShouldReturnHttp404() throws Exception {
        when(studentPortalService.lookupExamScheduleByMssv("99999999"))
                .thenThrow(new com.ess.common.exception.ResourceNotFoundException("Không tìm thấy sinh viên với MSSV: 99999999"));
        mvc.perform(get("/mvc/student/lookup").session(session("admin","ADMIN")).param("mssv","99999999"))
                .andExpect(status().isNotFound()).andExpect(view().name("mvc/portal/error"));
    }

    @Test
    void getMyExams_ShouldNotReturnOtherStudentsInSameRoom() throws Exception {
        var exam=StudentPersonalExamDTO.builder().sessionId(1L).subjectCode("IT101").subjectName("Cấu trúc dữ liệu")
                .sbd("SBD01").roomCode("A201").examDate("2026-12-20").timeSlot(1)
                .timeRange("07:00 – 08:30").status("PUBLISHED").durationMinutes(90)
                .examBatchCode("HK1 2026-2027").build();
        when(studentPortalService.getMyExamSchedule("22110001",null,null,null,null,null,null,null)).thenReturn(List.of(exam));
        var result=mvc.perform(get("/mvc/student").session(student())).andExpect(status().isOk())
                .andExpect(view().name("mvc/portal/student-exams")).andReturn();
        assertThat(exams(result)).hasSize(1);
        // Keep the pre-existing DTO shape contract independently of the retired JSON endpoint.
        var serialized=new ObjectMapper().valueToTree(exams(result).get(0));
        assertThat(serialized.get("durationMinutes").asInt()).isEqualTo(90);
        assertThat(serialized.get("examBatchCode").asText()).isEqualTo("HK1 2026-2027");
        assertThat(serialized.has("candidates")).isFalse();
        assertThat(serialized.has("otherStudents")).isFalse();
        assertThat(serialized.has("mssv")).isFalse();
    }

    @Test
    void exportMyExamsPdf_WhenMssvIsInvalid_ShouldReturnBadRequest() throws Exception {
        mvc.perform(get("/mvc/student/export.pdf").session(session("admin","ADMIN")).param("mssv","bad" + (char)34 + "mssv"))
                .andExpect(status().isBadRequest());
        verify(studentPortalService,never()).exportMyExamSchedulePdf("bad" + (char)34 + "mssv");
    }
}
