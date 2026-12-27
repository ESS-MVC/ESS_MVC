package com.ess.modules.portal.controller;

import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.portal.dto.EmailQueueLogItemDTO;
import com.ess.modules.portal.dto.PublishEmailQueueSummaryDTO;
import com.ess.modules.portal.dto.Reminder24hHistoryItemDTO;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.service.EmailNotificationService;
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

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(NotificationController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@AutoConfigureMockMvc
@DisplayName("[ESS-55][ESS-65] NotificationController WebMvc & RBAC Tests")
class NotificationControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AuthSessionService authSessions;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmailNotificationService emailNotificationService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("GET /notifications/publish-queue returns ApiResponse<PublishEmailQueueSummaryDTO>")
    void getPublishQueue_AsExamOfficer_ReturnsSummary() throws Exception {
        PublishEmailQueueSummaryDTO summary = PublishEmailQueueSummaryDTO.builder()
                .sentCount(10)
                .pendingCount(2)
                .failedCount(1)
                .recentLogs(List.of(EmailQueueLogItemDTO.builder()
                        .id(1L)
                        .recipientEmail("sv01@student.qnu.edu.vn")
                        .subject("[ESS] Thông báo lịch thi")
                        .status("FAILED")
                        .retryCount(3)
                        .errorMessage("SMTP error")
                        .updatedAt("2026-12-20T08:00:00")
                        .build()))
                .build();
        when(emailNotificationService.getPublishQueueSummary()).thenReturn(summary);

        mockMvc.perform(get("/notifications/publish-queue"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.sentCount").value(10))
                .andExpect(jsonPath("$.data.pendingCount").value(2))
                .andExpect(jsonPath("$.data.failedCount").value(1))
                .andExpect(jsonPath("$.data.recentLogs[0].recipientEmail").value("sv01@student.qnu.edu.vn"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /notifications/publish-queue/retry-failed retries failed emails and returns count")
    void retryFailedEmails_AsAdmin_ReturnsRetriedCount() throws Exception {
        when(emailNotificationService.retryFailedPublishEmails()).thenReturn(3);

        mockMvc.perform(post("/notifications/publish-queue/retry-failed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.retriedCount").value(3));
        verify(emailNotificationService).retryFailedPublishEmails();
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("GET /notifications/reminders-24h returns ApiResponse<Reminder24hSummaryDTO>")
    void getReminders24h_AsExamOfficer_ReturnsSummary() throws Exception {
        Reminder24hSummaryDTO summary = Reminder24hSummaryDTO.builder()
                .sentTodayCount(8)
                .lastScanAt("2026-12-19T07:00:00")
                .history(List.of(Reminder24hHistoryItemDTO.builder()
                        .id(5L)
                        .recipientEmail("gv01@qnu.edu.vn")
                        .examLabel("IT3011 - Phòng A201")
                        .sentAt("2026-12-19T07:00:05")
                        .status("SENT")
                        .build()))
                .build();
        when(emailNotificationService.getReminder24hSummary()).thenReturn(summary);

        mockMvc.perform(get("/notifications/reminders-24h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.sentTodayCount").value(8))
                .andExpect(jsonPath("$.data.history[0].examLabel").value("IT3011 - Phòng A201"));
    }

    @Test
    @WithMockUser(roles = "EXAM_OFFICER")
    @DisplayName("POST /notifications/reminders-24h/trigger works WITHOUT termId query param (FE compatibility)")
    void triggerReminder24h_WithoutTermId_ReturnsOkWrappedInApiResponse() throws Exception {
        when(emailNotificationService.triggerManual24hReminderScan(null)).thenReturn(
                Reminder24hSummaryDTO.builder().sentCount(1).sentTodayCount(5).lastScanAt("2026-12-19 07:00:00").history(List.of()).build()
        );

        mockMvc.perform(post("/notifications/reminders-24h/trigger"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.sentCount").value(1))
                .andExpect(jsonPath("$.data.sentTodayCount").value(5))
                .andExpect(jsonPath("$.data.lastScanAt").value("2026-12-19 07:00:00"));
        verify(emailNotificationService).triggerManual24hReminderScan(null);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /notifications/reminders-24h/trigger accepts optional termId query param")
    void triggerReminder24h_WithTermId_ForwardsTermId() throws Exception {
        when(emailNotificationService.triggerManual24hReminderScan(42L)).thenReturn(
                Reminder24hSummaryDTO.builder().sentCount(2).sentTodayCount(6).lastScanAt("2026-12-19 07:00:00").history(List.of()).build()
        );

        mockMvc.perform(post("/notifications/reminders-24h/trigger").param("termId", "42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.sentCount").value(2))
                .andExpect(jsonPath("$.data.sentTodayCount").value(6));
        verify(emailNotificationService).triggerManual24hReminderScan(42L);
    }

    @Test
    @WithMockUser(roles = "STUDENT")
    @DisplayName("ROLE_STUDENT is blocked with 403 Forbidden on notification monitoring endpoints")
    void notificationEndpoints_AsStudent_Returns403() throws Exception {
        mockMvc.perform(get("/notifications/publish-queue"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/notifications/reminders-24h/trigger"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Unauthenticated request is blocked with 401 Unauthorized")
    void notificationEndpoints_Unauthenticated_Returns401() throws Exception {
        mockMvc.perform(get("/notifications/publish-queue"))
                .andExpect(status().isUnauthorized());
    }
}
