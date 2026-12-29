package com.ess.modules.report.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.report.dto.ReportOverviewDTO;
import com.ess.modules.report.service.ReportService;
import com.ess.modules.report.service.ReportExportService;
import com.ess.modules.schedule.service.ScheduleExportService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.ReportingMvcController;
import com.ess.mvc.portal.PortalMvcErrors;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(ReportControllerTest.Config.class)
@WebAppConfiguration
class ReportControllerTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, ReportingMvcController.class, PortalMvcErrors.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean ReportService reports() { return mock(ReportService.class); }
        @Bean ReportExportService exports() { return mock(ReportExportService.class); }
        @Bean ScheduleExportService schedules() { return mock(ScheduleExportService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired ReportService reports;
    @Autowired ReportExportService exports;
    MockMvc mvc;
    @BeforeEach void setup() {
        reset(sessions,reports,exports);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    private MockHttpSession session(String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal("actor", "ROLE_"+role)));
        var s=new MockHttpSession(context.getServletContext());
        s.setAttribute(MvcSessionAuthenticationFilter.class.getName()+".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }

    @Test
    void classIsProtectedForAdminAndExamOfficer() throws Exception {
        PreAuthorize annotation=ReportingMvcController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(annotation);
        assertTrue(annotation.value().contains("ADMIN"));
        assertTrue(annotation.value().contains("EXAM_OFFICER"));
        mvc.perform(get("/mvc/reports").session(session("STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(get("/mvc/reports/export").session(session("TEACHER"))).andExpect(status().isForbidden());
        verifyNoInteractions(reports,exports);
        when(reports.getOverview(null,null,null,null)).thenReturn(ReportOverviewDTO.builder().build());
        mvc.perform(get("/mvc/reports").session(session("EXAM_OFFICER"))).andExpect(status().isOk());
    }

    @Test
    void getOverview_returnsReportInNativeView() throws Exception {
        var dto=ReportOverviewDTO.builder().scheduleId(10L).totalSessions(5).build();
        when(reports.getOverview(10L,null,null,null)).thenReturn(dto);
        var result=mvc.perform(get("/mvc/reports").param("scheduleId","10").session(session("ADMIN")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/reports"))
                .andExpect(header().string("Cache-Control","no-store")).andReturn();
        var overview=(ReportOverviewDTO)result.getModelAndView().getModel().get("overview");
        assertNotNull(overview);
        assertEquals(5,overview.getTotalSessions());
        verify(reports).getOverview(10L,null,null,null);
    }

    @Test
    void exportReport_returnsAttachmentBytes() throws Exception {
        byte[] payload=new byte[]{'P','K',3,4};
        when(exports.exportToExcel(10L,null,null,null)).thenReturn(payload);
        var result=mvc.perform(get("/mvc/reports/export").param("format","xlsx").param("scheduleId","10")
                        .session(session("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().bytes(payload))
                .andExpect(header().string("Cache-Control","no-store")).andReturn();
        var disposition=org.springframework.http.ContentDisposition.parse(result.getResponse().getHeader("Content-Disposition"));
        assertNotNull(disposition.getFilename());
        assertTrue(disposition.getFilename().endsWith(".xlsx"));
        verify(exports).exportToExcel(10L,null,null,null);
    }
}
