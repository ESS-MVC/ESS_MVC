package com.ess.modules.lecturer.controller;

import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.service.TeacherDutyFilter;
import com.ess.modules.lecturer.service.TeacherPortalService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.TeacherPortalMvcController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Native MVC session-chain equivalent of ESS-54 personal duty read/export contracts. */
@SpringJUnitConfig(TeacherPortalControllerTest.Config.class)
@WebAppConfiguration
class TeacherPortalControllerTest {
    private static final String BASE = "/mvc/teacher";
    private static final String FACULTY = "Công nghệ Thông tin";

    @org.springframework.boot.test.context.TestConfiguration
    @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, TeacherPortalMvcController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService authSessionService() { return mock(AuthSessionService.class); }
        @Bean TeacherPortalService portal() { return mock(TeacherPortalService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired TeacherPortalService teacherPortalService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(sessions, teacherPortalService);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession authenticated(String actor, String role) {
        String token = "test-teacher-duty-access-" + actor;
        when(sessions.authenticateAccess(token)).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(actor, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken(token).refreshToken("test-refresh").build());
        return session;
    }

    private MockHttpServletRequestBuilder filtered(String path, MockHttpSession session) {
        return get(path).session(session)
                .param("range", "WEEK").param("date", "2026-12-20").param("academicTerm", "HK1-2026-2027")
                .param("examScheduleId", "7").param("timeSlot", "2").param("subjectCode", "IT202")
                .param("roomCode", "B103").param("faculty", FACULTY);
    }

    private TeacherDutyFilter expectedFilter() {
        return TeacherDutyFilter.of("WEEK", "2026-12-20", "HK1-2026-2027", 7L, 2, "IT202", "B103", FACULTY);
    }

    @Test
    void getMySummary_WhenTeacher_ShouldRenderSummary() throws Exception {
        var summary = TeacherPortalSummaryDTO.builder().teacherId(1L).teacherCode("GV001")
                .maxDutySlots(8).assignedDutiesCount(3).build();
        when(teacherPortalService.getMySummary("GV001")).thenReturn(summary);
        mvc.perform(get(BASE).session(authenticated("GV001", "TEACHER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/teacher-duties"))
                .andExpect(model().attribute("summary", summary))
                .andExpect(model().attribute("summary", hasProperty("assignedDutiesCount", is(3))))
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(teacherPortalService).getMySummary("GV001");
    }

    @Test
    void getMyDutiesAndExport_WhenTeacher_ShouldRenderAndDownloadXlsx() throws Exception {
        var duties = List.of(TeacherDutyDTO.builder().sessionId(88L).subjectCode("IT202").roomCode("B103").build());
        when(teacherPortalService.getMyDuties("GV001", TeacherDutyFilter.all())).thenReturn(duties);
        when(teacherPortalService.exportMyDutiesExcel("GV001", TeacherDutyFilter.all())).thenReturn(new byte[]{1, 2, 3});
        var session = authenticated("GV001", "TEACHER");
        mvc.perform(get(BASE).session(session))
                .andExpect(status().isOk()).andExpect(model().attribute("duties", duties))
                .andExpect(model().attribute("duties", contains(hasProperty("subjectCode", is("IT202")))));
        mvc.perform(get(BASE + "/export.xlsx").session(session))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", containsString("lich-coi-thi-ca-nhan-GV001.xlsx")))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(new byte[]{1, 2, 3}));
    }

    @Test
    void getMyDutiesWithFiltersAndExportPdfIcs_ShouldRenderAndDownload() throws Exception {
        var filter = expectedFilter();
        var duties = List.of(TeacherDutyDTO.builder().sessionId(88L).subjectCode("IT202").studentCount(42).build());
        when(teacherPortalService.getMyDuties("GV001", filter)).thenReturn(duties);
        when(teacherPortalService.exportMyDutiesPdf("GV001", filter)).thenReturn(new byte[]{9, 9});
        byte[] ics = ("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:ess-duty-88@ess.local\r\n"
                + "END:VEVENT\r\nEND:VCALENDAR\r\n").getBytes(StandardCharsets.UTF_8);
        when(teacherPortalService.exportMyDutiesIcs("GV001", filter)).thenReturn(ics);
        var session = authenticated("GV001", "TEACHER");

        mvc.perform(filtered(BASE, session)).andExpect(status().isOk())
                .andExpect(model().attribute("duties", duties))
                .andExpect(model().attribute("duties", contains(hasProperty("studentCount", is(42)))));
        mvc.perform(filtered(BASE + "/export.pdf", session))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", containsString("lich-coi-thi-ca-nhan-GV001.pdf")))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(new byte[]{9, 9}));
        mvc.perform(filtered(BASE + "/export.ics", session))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", containsString("text/calendar")))
                .andExpect(header().string("Content-Disposition", containsString("lich-coi-thi-ca-nhan-GV001.ics")))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(ics))
                .andExpect(content().string(containsString("BEGIN:VCALENDAR")))
                .andExpect(content().string(containsString("BEGIN:VEVENT")))
                .andExpect(content().string(containsString("END:VEVENT")))
                .andExpect(content().string(containsString("END:VCALENDAR")));
        verify(teacherPortalService).getMyDuties("GV001", filter);
        verify(teacherPortalService).exportMyDutiesPdf("GV001", filter);
        verify(teacherPortalService).exportMyDutiesIcs("GV001", filter);
    }

    @ParameterizedTest
    @CsvSource({
            "xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "pdf,application/pdf", "ics,text/calendar"
    })
    void nativeMvcExportUsesPrincipalFiltersAndDownloadHeaders(String format, String mediaType) throws Exception {
        var filter = expectedFilter();
        byte[] bytes = {1, 2, 3};
        switch (format) {
            case "xlsx" -> when(teacherPortalService.exportMyDutiesExcel("GV001", filter)).thenReturn(bytes);
            case "pdf" -> when(teacherPortalService.exportMyDutiesPdf("GV001", filter)).thenReturn(bytes);
            case "ics" -> when(teacherPortalService.exportMyDutiesIcs("GV001", filter)).thenReturn(bytes);
            default -> throw new AssertionError(format);
        }
        mvc.perform(filtered(BASE + "/export." + format, authenticated("GV001", "TEACHER"))
                        .param("teacherCode", "OTHER"))
                .andExpect(status().isOk()).andExpect(content().bytes(bytes))
                .andExpect(header().string("Content-Type", startsWith(mediaType)))
                .andExpect(header().string("Content-Disposition", allOf(startsWith("attachment"),
                        containsString("lich-coi-thi-ca-nhan-GV001." + format))))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(result -> {
                    if ("ics".equals(format)) assertTrue(result.getResponse().getContentType().contains("UTF-8"));
                });
    }

    @Test
    void getMyDuties_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        var student = authenticated("22110001", "STUDENT");
        var officer = authenticated("OFFICER", "EXAM_OFFICER");
        for (var session : List.of(student, officer)) {
            mvc.perform(get(BASE).session(session)).andExpect(status().isForbidden());
            for (String format : List.of("xlsx", "pdf", "ics"))
                mvc.perform(get(BASE + "/export." + format).session(session)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(teacherPortalService);
    }

    @Test
    void getMySummary_WhenUnauthenticated_ShouldRedirectToLogin() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        mvc.perform(get(BASE + "/export.pdf")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(teacherPortalService);
    }
}
