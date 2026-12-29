package com.ess.modules.admin.controller;

import com.ess.common.dto.PageResponse;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.ess.modules.admin.service.AuditLogExportService;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.admin.MvcAdminPageAdvice;
import com.ess.mvc.admin.MvcAuditLogController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(AuditLogControllerTest.Config.class)
@WebAppConfiguration
@DisplayName("[ESS-64] Native audit log MVC, filters, exports and access")
class AuditLogControllerTest {
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, MvcAuditLogController.class, MvcAdminPageAdvice.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean AuditLogService auditLogService() { return mock(AuditLogService.class); }
        @Bean AuditLogExportService auditLogExportService() { return mock(AuditLogExportService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired AuditLogService auditLogService;
    @Autowired AuditLogExportService auditLogExportService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset(sessions, auditLogService, auditLogExportService);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void searchAuditLogs_WhenExamOfficerWithFilters_ShouldReturnPagedView() throws Exception {
        var filter = AuditFilterDTO.builder().action("DRAG_DROP_MOVE").build();
        var page = PageResponse.<AuditLogDTO>builder()
                .items(List.of(AuditLogDTO.builder().id(1L).action("DRAG_DROP_MOVE").build()))
                .page(0).size(10).totalElements(1).totalPages(1).build();
        when(auditLogService.searchAuditLogs(filter, 0, 10)).thenReturn(page);

        var result = mvc.perform(get("/mvc/audit-logs").session(authenticated("EXAM_OFFICER"))
                        .param("action", "DRAG_DROP_MOVE").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(view().name("mvc/admin/audit-logs"))
                .andExpect(model().attribute("selectedSize", 10))
                .andReturn();

        var results = assertInstanceOf(PageResponse.class, result.getModelAndView().getModel().get("results"));
        assertEquals(0, results.getPage());
        assertEquals(10, results.getSize());
        assertEquals(1L, results.getTotalElements());
        assertEquals(1, results.getTotalPages());
        assertEquals(1, results.getItems().size());
        var auditLog = assertInstanceOf(AuditLogDTO.class, results.getItems().get(0));
        assertEquals("DRAG_DROP_MOVE", auditLog.getAction());
        verify(auditLogService).searchAuditLogs(filter, 0, 10);
    }

    @Test
    void exportAuditLogs_WhenFormatExcelAndPdf_ShouldReturnMatchingAttachments() throws Exception {
        var filter = AuditFilterDTO.builder().action("DRAG_DROP_MOVE").build();
        byte[] xlsx = {1, 2};
        byte[] pdf = {3, 4};
        when(auditLogExportService.exportToExcel(filter)).thenReturn(xlsx);
        when(auditLogExportService.exportToPdf(filter)).thenReturn(pdf);

        var admin = authenticated("ADMIN");
        mvc.perform(get("/mvc/audit-logs/export").session(admin)
                        .param("format", "xlsx").param("action", "DRAG_DROP_MOVE"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"nhat-ky-thao-tac-lich-thi.xlsx\""))
                .andExpect(content().bytes(xlsx));

        mvc.perform(get("/mvc/audit-logs/export").session(admin)
                        .param("format", "pdf").param("action", "DRAG_DROP_MOVE"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"nhat-ky-thao-tac-lich-thi.pdf\""))
                .andExpect(content().bytes(pdf));

        verify(auditLogExportService).exportToExcel(filter);
        verify(auditLogExportService).exportToPdf(filter);
    }

    @Test
    void auditLogViewsAndExports_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        var student = authenticated("STUDENT");
        mvc.perform(get("/mvc/audit-logs").session(student))
                .andExpect(status().isForbidden())
                .andExpect(view().name("mvc/admin/operation-result"))
                .andExpect(model().attribute("accessDenied", true));
        mvc.perform(get("/mvc/audit-logs/export").session(student).param("format", "pdf"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(auditLogService, auditLogExportService);
    }

    @Test
    void searchAuditLogs_WhenUnauthenticated_ShouldRedirectToLogin() throws Exception {
        mvc.perform(get("/mvc/audit-logs"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(auditLogService, auditLogExportService);
    }

    private MockHttpSession authenticated(String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal("demo", "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return session;
    }
}
