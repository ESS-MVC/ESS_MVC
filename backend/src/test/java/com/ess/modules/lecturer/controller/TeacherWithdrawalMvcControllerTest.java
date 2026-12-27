package com.ess.modules.lecturer.controller;

import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.dto.*;
import com.ess.modules.lecturer.service.TeacherDutyFilter;
import com.ess.modules.lecturer.service.TeacherPortalService;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.TeacherPortalMvcController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Migrates all teacher withdrawal contract cases from the removed REST routes to the actual MVC session chain. */
@SpringJUnitConfig(TeacherWithdrawalMvcControllerTest.Config.class)
@WebAppConfiguration
class TeacherWithdrawalMvcControllerTest {
    @org.springframework.boot.test.context.TestConfiguration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, TeacherPortalMvcController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService authSessionService() { return mock(AuthSessionService.class); }
        @Bean TeacherPortalService teacherPortal() { return mock(TeacherPortalService.class); }
        @Bean TeacherPortalController legacyReadExports(TeacherPortalService teacherPortal) {
            return new TeacherPortalController(teacherPortal, teacherPortal);
        }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired TeacherPortalService portal;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions, portal);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockHttpSession authenticated(String actor, String role) {
        String token = "test-access-" + actor;
        when(sessions.authenticateAccess(token)).thenReturn(Optional.of(
                new AuthSessionService.ActivePrincipal(actor, "ROLE_" + role)));
        var session = new MockHttpSession(context.getServletContext());
        session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                TokenDTO.builder().accessToken(token).refreshToken("refresh").build());
        return session;
    }

    @Test
    void cancelPendingWithdrawal_WhenTeacher_UsesPostFormAndActor() throws Exception {
        mvc.perform(post("/mvc/teacher/withdrawals/55/cancel")
                        .session(authenticated("GV001", "TEACHER")).with(csrf()))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(portal).cancelPendingWithdrawal("GV001", 55L);
    }

    @Test
    void swapEndpoints_WhenTeacher_UseRequestModelAndAuthenticatedForms() throws Exception {
        var candidate = EligibleReplacementOptionDTO.builder()
                .id(2L).teacherCode("GV002").fullName("ThS. B")
                .facultyName("Công nghệ Thông tin").currentDutyCount(1).build();
        var assigned = TeacherDutyDTO.builder().sessionId(88L).subjectCode("IT202").build();
        when(portal.getMyDuties("GV001", TeacherDutyFilter.all())).thenReturn(List.of(assigned));
        when(portal.getSwapCandidates("GV001", 88L)).thenReturn(List.of(candidate));
        IncomingSwapRequestDTO incoming = IncomingSwapRequestDTO.builder()
                .id(100L).sessionId(88L).subjectName("Hệ điều hành")
                .status("PENDING_PEER").statusLabel("Chờ GV xác nhận")
                .requesterName("TS. A").requesterCode("GV001").reason("Nhờ đổi ca").build();
        when(portal.getIncomingSwapRequests("GV001")).thenReturn(List.of(incoming));
        when(portal.confirmPeerSwap("GV001", 100L)).thenReturn(MyWithdrawalRequestDTO.builder()
                .id(100L).status("PENDING").statusLabel("Chờ Khảo thí duyệt").build());
        when(portal.rejectPeerSwap("GV001", 101L, "Bận thi")).thenReturn(MyWithdrawalRequestDTO.builder()
                .id(101L).status("REJECTED").statusLabel("Từ chối").build());

        var teacher = authenticated("GV001", "TEACHER");
        mvc.perform(get("/mvc/teacher/withdrawals/new").param("sessionId", "88").session(teacher))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/withdrawal-form"))
                .andExpect(model().attribute("exam", assigned))
                .andExpect(model().attribute("candidates", contains(candidate)));
        var result = mvc.perform(get("/mvc/teacher/withdrawals").session(teacher))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/teacher-requests"))
                .andExpect(model().attribute("incomingRequests", contains(incoming)))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
        var model = new ObjectMapper().valueToTree(result.getModelAndView().getModel().get("incomingRequests"));
        assertEquals("PENDING_PEER", model.get(0).path("status").asText());
        assertEquals("Chờ GV xác nhận", model.get(0).path("statusLabel").asText());
        assertEquals("TS. A", model.get(0).path("requesterName").asText());
        assertFalse(model.get(0).has("reviewNote"));
        assertFalse(model.get(0).has("substituteName"));
        assertFalse(model.get(0).has("assignedInvigilatorId"));

        mvc.perform(post("/mvc/teacher/withdrawals/100/confirm").session(teacher).with(csrf()))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals")).andExpect(flash().attributeExists("success"));
        mvc.perform(post("/mvc/teacher/withdrawals/101/reject").session(teacher).with(csrf()).param("reason", "Bận thi"))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(portal).getSwapCandidates("GV001", 88L);
        verify(portal).getIncomingSwapRequests("GV001");
        verify(portal).confirmPeerSwap("GV001", 100L);
        verify(portal).rejectPeerSwap("GV001", 101L, "Bận thi");
    }

    @Test
    void swapEndpoints_WhenStudent_ShouldReturnHttp403() throws Exception {
        var student = authenticated("22110001", "STUDENT");
        mvc.perform(get("/mvc/teacher/withdrawals/new").param("sessionId", "88").session(student))
                .andExpect(status().isForbidden());
        mvc.perform(get("/mvc/teacher/withdrawals").session(student)).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/teacher/withdrawals/88/confirm").session(student).with(csrf()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(portal);
    }

    @Test
    void getAndSubmitWithdrawals_WhenTeacher_RequiresEvidenceAndRedirects() throws Exception {
        MyWithdrawalRequestDTO dto = MyWithdrawalRequestDTO.builder()
                .id(10L).sessionId(88L).subjectName("Hệ điều hành").status("PENDING").reason("Bận họp").build();
        when(portal.getMyWithdrawalRequests("GV001")).thenReturn(List.of(dto));
        var teacher = authenticated("GV001", "TEACHER");
        mvc.perform(get("/mvc/teacher/withdrawals").session(teacher))
                .andExpect(status().isOk()).andExpect(model().attribute("sentRequests", contains(dto)));

        mvc.perform(multipart("/mvc/teacher/withdrawals").session(teacher)
                        .param("sessionId", "88").param("reason", "Bận họp").param("suggestedReplacement", "GV002").with(csrf()))
                .andExpect(status().isBadRequest());
        verify(portal, never()).submitWithdrawalRequest(any(), any(), any(), any(), any());

        var evidence = new MockMultipartFile("evidence", "minh-chung.pdf", "application/pdf",
                "%PDF-1.4".getBytes(StandardCharsets.UTF_8));
        when(portal.submitWithdrawalRequest(eq("GV001"), eq(88L), eq("Bận họp"), eq("GV002"), any())).thenReturn(dto);
        mvc.perform(multipart("/mvc/teacher/withdrawals").file(evidence).session(teacher)
                        .param("sessionId", "88").param("reason", "Bận họp").param("suggestedReplacement", "GV002").with(csrf()))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(portal).submitWithdrawalRequest("GV001", 88L, "Bận họp", "GV002", evidence);
    }

    @Test
    void rejectPeerSwap_WhenReasonOmitted_UsesEmptyReason() throws Exception {
        mvc.perform(post("/mvc/teacher/withdrawals/101/reject").session(authenticated("GV001","TEACHER")).with(csrf()))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals"));
        verify(portal).rejectPeerSwap("GV001", 101L, "");
    }

    @Test
    void noOtherTeachersDutyOrMutationWithoutCsrf() throws Exception {
        when(portal.getMyDuties("GV001", TeacherDutyFilter.all())).thenReturn(List.of());
        var teacher = authenticated("GV001", "TEACHER");
        mvc.perform(get("/mvc/teacher/withdrawals/new").param("sessionId", "88").session(teacher))
                .andExpect(status().isNotFound());
        mvc.perform(post("/mvc/teacher/withdrawals/101/cancel").session(teacher))
                .andExpect(status().isForbidden());
        verify(portal, never()).getSwapCandidates(any(), any());
        verify(portal, never()).cancelPendingWithdrawal(any(), any());
    }
}
