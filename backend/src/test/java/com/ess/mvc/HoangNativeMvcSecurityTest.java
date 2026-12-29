package com.ess.mvc;

import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.portal.dto.PublishEmailQueueSummaryDTO;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.service.EmailNotificationService;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import com.ess.mvc.people.StudentManagementMvcController;
import com.ess.mvc.portal.NotificationMvcController;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(HoangNativeMvcSecurityTest.Config.class)
@WebAppConfiguration
class HoangNativeMvcSecurityTest {
    @Configuration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, StudentManagementMvcController.class, NotificationMvcController.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService sessions() { return mock(AuthSessionService.class); }
        @Bean StudentService students() { return mock(StudentService.class); }
        @Bean StudentFlagDetectionService flags() { return mock(StudentFlagDetectionService.class); }
        @Bean EmailNotificationService mail() { return mock(EmailNotificationService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
        @Bean @Primary Validator studentValidator() { return new LocalValidatorFactoryBean(); }
    }
    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired StudentService students;
    @Autowired EmailNotificationService mail;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions, students, mail);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession session(String user, String role) {
        when(sessions.authenticateAccess("access")).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(user, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.TOKEN_ATTRIBUTE,
                TokenDTO.builder().accessToken("access").refreshToken("refresh").build());
        return session;
    }

    private List<StudentDTO> rows() {
        var published = StudentDTO.builder().source("REGISTRATION").id(7L).registrationId(7L)
                .semesterId("2026.1").scheduleId(11L).scheduleStatus("PUBLISHED").mssv("SV01")
                .subjectCode("MH1").sbd("PUBLIC").seatNumber(12).build();
        var draft = StudentDTO.builder().source("REGISTRATION").id(8L).registrationId(8L).enrollmentId(9L)
                .semesterId("2026.2").scheduleId(22L).scheduleStatus("DRAFT").mssv("SV01")
                .subjectCode("MH1").sbd("HIDDEN").seatNumber(4).build();
        var collision = StudentDTO.builder().source("ENROLLMENT").id(7L).enrollmentId(7L)
                .semesterId("2026.3").mssv("SV01").subjectCode("MH2")
                .scheduleId(99L).scheduleStatus("PUBLISHED").sbd("MUST-MASK").seatNumber(8).build();
        var nullStatus = StudentDTO.builder().source("REGISTRATION").id(10L).registrationId(10L)
                .mssv("SV01").subjectCode("MH3").sbd("UNKNOWN").seatNumber(7).build();
        return List.of(published, draft, collision, nullStatus);
    }

    @Test void selfRegistrationCannotSeeUnpublishedSeatOrCrossSourceId() throws Exception {
        List<StudentDTO> original = rows();
        when(students.getRegistrationsByMssv("SV01")).thenReturn(original);
        var result = mvc.perform(get("/mvc/students/SV01").session(session("SV01", "STUDENT")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/people/student-detail"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        @SuppressWarnings("unchecked")
        List<StudentDTO> visible = (List<StudentDTO>) result.getModelAndView().getModel().get("rows");
        assertThat(visible).hasSize(4);
        assertThat(visible.get(0).getSbd()).isEqualTo("PUBLIC");
        assertThat(visible.get(0).getSeatNumber()).isEqualTo(12);
        assertThat(visible.subList(1,4)).allSatisfy(row -> {
            assertThat(row.getSbd()).isNull();
            assertThat(row.getSeatNumber()).isZero();
            assertThat(row.getRegistrationId()).isNull();
            assertThat(row.getScheduleId()).isNull();
            assertThat(row.getScheduleStatus()).isNull();
        });
        assertThat(visible.get(1).getSemesterId()).isEqualTo("2026.2");
        assertThat(visible.get(1).getEnrollmentId()).isEqualTo(9L);
        assertThat(visible.get(2).getEnrollmentId()).isEqualTo(7L);
        assertThat(original.get(1).getSbd()).isEqualTo("HIDDEN");
    }

    @ParameterizedTest @ValueSource(strings={"ADMIN", "EXAM_OFFICER"})
    void staffStillSeesFullRows(String role) throws Exception {
        var original = rows();
        when(students.getRegistrationsByMssv("SV01")).thenReturn(original);
        mvc.perform(get("/mvc/students/SV01").session(session("staff", role)))
                .andExpect(status().isOk()).andExpect(model().attribute("rows", original))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test void otherStudentCannotReadRegistration() throws Exception {
        mvc.perform(get("/mvc/students/SV01").session(session("SV02", "STUDENT")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(students);
    }

    @ParameterizedTest @ValueSource(strings={"ADMIN", "EXAM_OFFICER"})
    void staffCanReadAndRequestNotificationActions(String role) throws Exception {
        var actor = session("staff", role);
        var queue = PublishEmailQueueSummaryDTO.builder().failedCount(2).recentLogs(List.of()).build();
        var summary = Reminder24hSummaryDTO.builder().sentCount(3).history(List.of()).build();
        when(mail.getPublishQueueSummary()).thenReturn(queue);
        when(mail.getReminder24hSummary()).thenReturn(summary);
        when(mail.retryFailedPublishEmails()).thenReturn(2);
        when(mail.triggerManual24hReminderScan(22L)).thenReturn(summary);
        mvc.perform(get("/mvc/notifications").session(actor))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/notifications"))
                .andExpect(model().attribute("queue", queue)).andExpect(model().attribute("reminders", summary))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(post("/mvc/notifications/publish-queue/retry-failed").session(actor).with(csrf()))
                .andExpect(redirectedUrl("/mvc/notifications")).andExpect(flash().attributeExists("success"));
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()).param("scheduleId","22"))
                .andExpect(redirectedUrl("/mvc/notifications")).andExpect(flash().attributeExists("success"));
        verify(mail).retryFailedPublishEmails();
        verify(mail).triggerManual24hReminderScan(22L);
        verify(mail, never()).triggerManual24hReminderScan(null);
    }

    @ParameterizedTest @ValueSource(strings={"STUDENT", "TEACHER"})
    void forbiddenRolesCannotReadOrDispatchNotifications(String role) throws Exception {
        var actor = session("user", role);
        mvc.perform(get("/mvc/notifications").session(actor)).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/notifications/publish-queue/retry-failed").session(actor).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(mail);
    }

    @Test void invalidScopeAndMissingCsrfNeverDispatchEmail() throws Exception {
        var actor = session("staff","ADMIN");
        mvc.perform(post("/mvc/notifications/publish-queue/retry-failed").session(actor)).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor)).andExpect(status().isForbidden());
        for (String bad : List.of("0","-1","HK1","9999999999999999999")) {
            mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()).param("scheduleId",bad))
                    .andExpect(redirectedUrl("/mvc/notifications")).andExpect(flash().attributeExists("error"));
        }
        verifyNoInteractions(mail);
    }

    @Test void omittedReminderScheduleMeansAllEligibleSchedules() throws Exception {
        var actor = session("staff","EXAM_OFFICER");
        when(mail.triggerManual24hReminderScan(null)).thenReturn(Reminder24hSummaryDTO.builder().sentCount(0).build());
        mvc.perform(post("/mvc/notifications/reminders-24h/trigger").session(actor).with(csrf()))
                .andExpect(redirectedUrl("/mvc/notifications"));
        verify(mail).triggerManual24hReminderScan(null);
    }
}
