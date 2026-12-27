package com.ess.modules.admin.controller;

import com.ess.common.dto.PageResponse;
import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.ess.modules.admin.service.AuditLogExportService;
import com.ess.modules.admin.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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

@WebMvcTest(AuditLogController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
@DisplayName("[ESS-64] AuditLogController Enterprise Unit Tests")
class AuditLogControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuditLogService auditLogService;

    @MockitoBean
    private AuditLogExportService auditLogExportService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("searchAuditLogs_WhenExamOfficerWithFilters_ShouldReturnPagedResponse")
    void searchAuditLogs_WhenExamOfficerWithFilters_ShouldReturnPagedResponse() throws Exception {
        PageResponse<AuditLogDTO> page = PageResponse.<AuditLogDTO>builder()
                .items(List.of(AuditLogDTO.builder().id(1L).action("DRAG_DROP_MOVE").build()))
                .page(0).size(10).totalElements(1).totalPages(1).build();
        when(auditLogService.searchAuditLogs(any(), eq(0), eq(10))).thenReturn(page);

        mockMvc.perform(get("/audit-logs")
                        .param("action", "DRAG_DROP_MOVE")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].action").value("DRAG_DROP_MOVE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("exportAuditLogs_WhenFormatExcelAndPdf_ShouldReturnMatchingContentTypes")
    void exportAuditLogs_WhenFormatExcelAndPdf_ShouldReturnMatchingContentTypes() throws Exception {
        when(auditLogExportService.exportToExcel(any())).thenReturn(new byte[]{1, 2});
        when(auditLogExportService.exportToPdf(any())).thenReturn(new byte[]{3, 4});

        mockMvc.perform(get("/audit-logs/export").param("format", "xlsx"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

        mockMvc.perform(get("/audit-logs/export").param("format", "pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PDF_VALUE));
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("searchAuditLogs_WhenStudentRole_ShouldReturnHttp403")
    void searchAuditLogs_WhenStudentRole_ShouldReturnHttp403() throws Exception {
        mockMvc.perform(get("/audit-logs"))
                .andExpect(status().isForbidden());
        verify(auditLogService, never()).searchAuditLogs(any(), eq(0), eq(20));
    }

    @Test
    @DisplayName("searchAuditLogs_WhenUnauthenticated_ShouldReturnHttp401")
    void searchAuditLogs_WhenUnauthenticated_ShouldReturnHttp401() throws Exception {
        mockMvc.perform(get("/audit-logs"))
                .andExpect(status().isUnauthorized());
    }
}
