package com.ess.modules.portal.controller;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.portal.dto.*;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.NotificationMvcController;
import com.ess.mvc.portal.PortalMvcErrors;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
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
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(NotificationControllerTest.Config.class)
@WebAppConfiguration
@DisplayName("[ESS-55][ESS-65] Native notification MVC and RBAC")
class NotificationControllerTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, NotificationMvcController.class, PortalMvcErrors.class})
    static class Config {
        @Bean AuthService auth() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean EmailNotificationService notifications() { return mock(EmailNotificationService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired EmailNotificationService notifications;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions,notifications);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    private MockHttpSession session(String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal("staff", "ROLE_" + role)));
        var s=new MockHttpSession(context.getServletContext());
        // Same server-side session attribute written by the MVC login handler.
        s.setAttribute(MvcSessionAuthenticationFilter.class.getName()+".tokens",
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return s;
    }

    @Test
    void getPublishQueue_AsExamOfficer_ReturnsSummary() throws Exception {
        var summary=PublishEmailQueueSummaryDTO.builder().sentCount(10).pendingCount(2).failedCount(1)
                .recentLogs(List.of(EmailQueueLogItemDTO.builder().id(1L)
                        .recipientEmail("sv01@example.test").subject("[ESS] Thông báo lịch thi")
                        .status("FAILED").retryCount(3).errorMessage("SMTP error")
                        .updatedAt("2026-12-20T08:00:00").build())).build();
        when(notifications.getPublishQueueSummary()).thenReturn(summary);
        when(notifications.getReminder24hSummary()).thenReturn(Reminder24hSummaryDTO.builder().history(List.of()).build());
        var result=mvc.perform(get("/mvc/notifications").session(session("EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/notifications"))
                .andExpect(header().string("Cache-Control","no-store")).andReturn();
        var queue=(PublishEmailQueueSummaryDTO)result.getModelAndView().getModel().get("queue");
        assertThat(queue.getSentCount()).isEqualTo(10);
        assertThat(queue.getPendingCount()).isEqualTo(2);
        assertThat(queue.getFailedCount()).isEqualTo(1);
        assertThat(queue.getRecentLogs().get(0).getRecipientEmail()).isEqualTo("sv01@example.test");
        verify(notifications).getPublishQueueSummary();
    }

    @Test
    void retryFailedEmails_AsAdmin_ReturnsRetriedCount() throws Exception {
        when(notifications.retryFailedPublishEmails()).thenReturn(3);
        mvc.perform(post("/mvc/notifications/publish-queue/retry-failed").session(session("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/mvc/notifications"))
                .andExpect(flash().attribute("success","Đã yêu cầu gửi lại 3 email."));
        verify(notifications).retryFailedPublishEmails();
    }

    @Test
    void getReminders24h_AsExamOfficer_ReturnsSummary() throws Exception {
        var summary=Reminder24hSummaryDTO.builder().sentTodayCount(8).lastScanAt("2026-12-19T07:00:00")
                .history(List.of(Reminder24hHistoryItemDTO.builder().id(5L)
                        .recipientEmail("gv01@example.test").examLabel("IT3011 - Phòng A201")
                        .sentAt("2026-12-19T07:00:05").status("SENT").build())).build();
        when(notifications.getPublishQueueSummary()).thenReturn(PublishEmailQueueSummaryDTO.builder().recentLogs(List.of()).build());
        when(notifications.getReminder24hSummary()).thenReturn(summary);
        var result=mvc.perform(get("/mvc/notifications").session(session("EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/notifications")).andReturn();
        var reminders=(Reminder24hSummaryDTO)result.getModelAndView().getModel().get("reminders");
        assertThat(reminders.getSentTodayCount()).isEqualTo(8);
        assertThat(reminders.getHistory().get(0).getExamLabel()).isEqualTo("IT3011 - Phòng A201");
    }

    @Test
    void triggerReminder24h_WithoutScheduleId_ReturnsCountAndRefreshedSummary() throws Exception {
        var summary=Reminder24hSummaryDTO.builder().sentCount(1).sentTodayCount(5)
                .lastScanAt("2026-12-19 07:00:00").history(List.of()).build();
        when(notifications.triggerManual24hReminderScan(null)).thenReturn(summary);
        when(notifications.getReminder24hSummary()).thenReturn(summary);
        when(notifications.getPublishQueueSummary()).thenReturn(PublishEmailQueueSummaryDTO.builder().recentLogs(List.of()).build());
        var actor=session("EXAM_OFFICER");
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()))
                .andExpect(redirectedUrl("/mvc/notifications"))
                .andExpect(flash().attribute("success","Đã quét nhắc lịch thi. Số email đã gửi: 1"));
        verify(notifications).triggerManual24hReminderScan(null);
        var result=mvc.perform(get("/mvc/notifications").session(actor))
                .andExpect(status().isOk()).andReturn();
        var reminders=(Reminder24hSummaryDTO)result.getModelAndView().getModel().get("reminders");
        assertThat(reminders.getSentTodayCount()).isEqualTo(5);
        assertThat(reminders.getLastScanAt()).isEqualTo("2026-12-19 07:00:00");
    }

    @Test
    void triggerReminder24h_WithScheduleId_ForwardsScheduleId() throws Exception {
        var summary=Reminder24hSummaryDTO.builder().sentCount(2).sentTodayCount(6)
                .lastScanAt("2026-12-19 07:00:00").history(List.of()).build();
        when(notifications.triggerManual24hReminderScan(42L)).thenReturn(summary);
        when(notifications.getReminder24hSummary()).thenReturn(summary);
        when(notifications.getPublishQueueSummary()).thenReturn(PublishEmailQueueSummaryDTO.builder().recentLogs(List.of()).build());
        var actor=session("ADMIN");
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()).param("scheduleId","42"))
                .andExpect(redirectedUrl("/mvc/notifications"))
                .andExpect(flash().attribute("success","Đã quét nhắc lịch thi. Số email đã gửi: 2"));
        verify(notifications).triggerManual24hReminderScan(42L);
        var result=mvc.perform(get("/mvc/notifications").session(actor)).andExpect(status().isOk()).andReturn();
        var reminders=(Reminder24hSummaryDTO)result.getModelAndView().getModel().get("reminders");
        assertThat(reminders.getSentTodayCount()).isEqualTo(6);
    }

    @Test
    void notificationEndpoints_AsStudent_Returns403() throws Exception {
        var actor=session("STUDENT");
        mvc.perform(get("/mvc/notifications").session(actor)).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(notifications);
    }

    @Test
    void notificationEndpoints_Unauthenticated_RedirectsLogin() throws Exception {
        mvc.perform(get("/mvc/notifications")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/mvc/login"));
        verifyNoInteractions(notifications);
    }
}
