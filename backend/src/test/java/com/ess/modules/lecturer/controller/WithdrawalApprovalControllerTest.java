package com.ess.modules.lecturer.controller;

import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.config.MaintenanceModeFilter;
import com.ess.config.RateLimitingFilter;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthService;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import com.ess.modules.lecturer.service.WithdrawalEvidenceStorage;
import com.ess.mvc.MvcSecurityConfig;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import com.ess.mvc.portal.WithdrawalReviewMvcController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(WithdrawalApprovalControllerTest.Config.class)
@WebAppConfiguration
class WithdrawalApprovalControllerTest {
    @org.springframework.boot.test.context.TestConfiguration @EnableWebMvc @EnableWebSecurity @EnableMethodSecurity
    @Import({MvcSecurityConfig.class, WithdrawalReviewMvcController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean AuthService authService() { return mock(AuthService.class); }
        @Bean AuthSessionService authSessionService() { return mock(AuthSessionService.class); }
        @Bean InvigilatorDutyService invigilatorDutyService() { return mock(InvigilatorDutyService.class); }
        @Bean MaintenanceModeFilter maintenance() { return new MaintenanceModeFilter(); }
        @Bean RateLimitingFilter rateLimiter() { return new RateLimitingFilter(); }
    }

    @Autowired WebApplicationContext context;
    @Autowired AuthSessionService sessions;
    @Autowired InvigilatorDutyService duty;
    MockMvc mvc;

    @BeforeEach void setup() {
        reset(sessions, duty);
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
    void listWithdrawRequests_WhenExamOfficer_ReturnsFilteredQueue() throws Exception {
        var item = WithdrawalApprovalItemDTO.builder().id(10L).sessionId(88L)
                .status("PENDING").statusLabel("Cho Khao thi duyet").build();
        when(duty.listWithdrawRequestsForReview("CNTT", "PENDING", "HK1")).thenReturn(List.of(item));
        mvc.perform(get("/mvc/withdrawals").session(authenticated("khaothi", "EXAM_OFFICER"))
                        .param("faculty", "CNTT").param("status", "PENDING").param("academicTerm", "HK1"))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/review-list"))
                .andExpect(model().attribute("requests", contains(item)))
                .andExpect(model().attribute("status", "PENDING"))
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(duty).listWithdrawRequestsForReview("CNTT", "PENDING", "HK1");
    }

    @Test
    void getEligibleReplacements_WhenExamOfficer_ReturnsListInDetailModel() throws Exception {
        var item = WithdrawalApprovalItemDTO.builder().id(10L).status("PENDING").build();
        var candidate = EligibleReplacementOptionDTO.builder()
                .id(2L).teacherCode("GV002").fullName("Teacher B").currentDutyCount(1).build();
        when(duty.listWithdrawRequestsForReview(null, "ALL", null)).thenReturn(List.of(item));
        when(duty.getEligibleReplacements(10L)).thenReturn(List.of(candidate));
        mvc.perform(get("/mvc/withdrawals/10").session(authenticated("khaothi", "EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/review-detail"))
                .andExpect(model().attribute("requestItem", item))
                .andExpect(model().attribute("canReview", true))
                .andExpect(model().attribute("replacements", contains(candidate)));
        verify(duty).getEligibleReplacements(10L);
    }

    @Test
    void approve_WhenExamOfficer_DelegatesExactForm() throws Exception {
        mvc.perform(post("/mvc/withdrawals/10/approve").session(authenticated("khaothi", "EXAM_OFFICER"))
                        .with(csrf()).param("replacementInvigilatorId", "2"))
                .andExpect(redirectedUrl("/mvc/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(duty).approveWithdrawRequest(10L, 2L, "khaothi");
    }

    @Test
    void approveOrReject_WhenAdmin_ReturnsHttp403ButCanRead() throws Exception {
        var item = WithdrawalApprovalItemDTO.builder().id(10L).status("PENDING").build();
        when(duty.listWithdrawRequestsForReview(null, "ALL", null)).thenReturn(List.of(item));
        var admin = authenticated("admin", "ADMIN");
        mvc.perform(get("/mvc/withdrawals/10").session(admin))
                .andExpect(status().isOk()).andExpect(model().attribute("canReview", false))
                .andExpect(model().attributeDoesNotExist("replacements"));
        mvc.perform(post("/mvc/withdrawals/10/approve").session(admin)
                        .with(csrf()).param("replacementInvigilatorId", "2")).andExpect(status().isForbidden());
        mvc.perform(post("/mvc/withdrawals/10/reject").session(admin)
                        .with(csrf()).param("reason", "Missing evidence")).andExpect(status().isForbidden());
        verify(duty, never()).getEligibleReplacements(any());
        verify(duty, never()).approveWithdrawRequest(any(), any(), any());
        verify(duty, never()).rejectWithdrawRequest(any(), any(), any());
    }

    @Test
    void reject_WhenExamOfficer_DelegatesReasonAndReviewer() throws Exception {
        mvc.perform(post("/mvc/withdrawals/10/reject").session(authenticated("khaothi", "EXAM_OFFICER"))
                        .with(csrf()).param("reason", "Missing evidence"))
                .andExpect(redirectedUrl("/mvc/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(duty).rejectWithdrawRequest(10L, "Missing evidence", "khaothi");
    }

    @Test
    void uploadAttachment_WhenTeacher_DelegatesNonPrivilegedActorAndExactBytes() throws Exception {
        byte[] bytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        var file = new MockMultipartFile("file", "evidence.pdf", "application/pdf", bytes);
        when(duty.uploadWithdrawAttachment(eq(10L), eq("evidence.pdf"), aryEq(bytes), eq("GV001"), eq(false)))
                .thenReturn(Map.of("mimeType", "application/pdf", "fileName", "evidence.pdf"));
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").file(file)
                        .session(authenticated("GV001", "TEACHER")).with(csrf()))
                .andExpect(redirectedUrl("/mvc/teacher/withdrawals")).andExpect(flash().attributeExists("success"));
        verify(duty).uploadWithdrawAttachment(eq(10L), eq("evidence.pdf"), aryEq(bytes), eq("GV001"), eq(false));
    }

    @Test
    void attachmentOfOtherTeacher_WhenServiceDenies_ReturnsHttp403() throws Exception {
        var file = new MockMultipartFile("file", "evidence.pdf", "application/pdf", "%PDF-1.4".getBytes(StandardCharsets.UTF_8));
        doThrow(new AccessDeniedException("No ownership")).when(duty).uploadWithdrawAttachment(
                eq(77L), any(), any(), eq("GV001"), eq(false));
        doThrow(new AccessDeniedException("No ownership")).when(duty).loadWithdrawAttachment(77L, "GV001", false);
        var teacher = authenticated("GV001", "TEACHER");
        mvc.perform(multipart("/mvc/withdrawals/77/evidence").file(file).session(teacher).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/mvc/withdrawals/77/evidence").session(teacher)).andExpect(status().isForbidden());
        verify(duty).loadWithdrawAttachment(77L, "GV001", false);
    }

    @Test
    void previewAttachment_WhenExamOfficer_ReturnsProtectedExactDownloadBytes() throws Exception {
        byte[] bytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        when(duty.loadWithdrawAttachment(10L, "khaothi", true))
                .thenReturn(new InvigilatorDutyService.AttachmentContent(bytes, "application/pdf", "evidence.pdf"));
        mvc.perform(get("/mvc/withdrawals/10/evidence").session(authenticated("khaothi", "EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(bytes)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")));
    }

    @Test
    void peerPendingDialogUsesPrivateFragmentWithoutApprovalCandidates() throws Exception {
        var item = WithdrawalApprovalItemDTO.builder().id(10L).status("PENDING_PEER")
                .createdAt("2026-12-20T08:30").suggestedReplacement("GV nhận").build();
        when(duty.listWithdrawRequestsForReview(null, "ALL", null)).thenReturn(List.of(item));

        mvc.perform(get("/mvc/withdrawals/10/dialog").session(authenticated("khaothi", "EXAM_OFFICER")))
                .andExpect(status().isOk()).andExpect(view().name("mvc/portal/review-detail :: requestDetail"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(model().attribute("requestItem", item))
                .andExpect(model().attributeDoesNotExist("replacements"));

        mvc.perform(get("/mvc/withdrawals/10/dialog").session(authenticated("GV001", "TEACHER")))
                .andExpect(status().isForbidden());
        verify(duty, never()).getEligibleReplacements(anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"pdf", "png", "jpg"})
    void authenticatedOwnerPreviewsOnlyDetectedSupportedTypesWithPrivateHeaders(String extension) throws Exception {
        byte[] bytes;
        if ("pdf".equals(extension)) {
            bytes = "%PDF-1.4\nfixture\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        } else {
            var out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), extension, out);
            bytes = out.toByteArray();
        }
        var storage = new WithdrawalEvidenceStorage();
        String realMime = storage.detectRealMimeType(bytes);
        when(duty.loadWithdrawAttachment(10L, "GV001", false)).thenReturn(
                new InvigilatorDutyService.AttachmentContent(bytes, "application/octet-stream", "opaque"));
        when(duty.detectRealMimeType(aryEq(bytes))).thenReturn(realMime);

        mvc.perform(get("/mvc/withdrawals/10/evidence/preview").session(authenticated("GV001", "TEACHER")))
                .andExpect(status().isOk()).andExpect(content().contentType(realMime))
                .andExpect(content().bytes(bytes)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline;")));
    }

    @Test
    void previewDoesNotServeAnUnsupportedOrIncompleteFileAndDeniesNonOwners() throws Exception {
        var storage = new WithdrawalEvidenceStorage();
        byte[] unsupported = "plain document".getBytes(StandardCharsets.US_ASCII);
        byte[] incomplete = "%PDF-1.4".getBytes(StandardCharsets.US_ASCII);
        var officer = authenticated("khaothi", "EXAM_OFFICER");
        for (byte[] bytes : List.of(unsupported, incomplete)) {
            when(duty.loadWithdrawAttachment(10L, "khaothi", true)).thenReturn(
                    new InvigilatorDutyService.AttachmentContent(bytes, "application/pdf", "claimed.pdf"));
            when(duty.detectRealMimeType(aryEq(bytes))).thenReturn(storage.detectRealMimeType(bytes));

            mvc.perform(get("/mvc/withdrawals/10/evidence/preview").session(officer))
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
        }
        doThrow(new AccessDeniedException("No ownership")).when(duty).loadWithdrawAttachment(10L, "GV001", false);
        mvc.perform(get("/mvc/withdrawals/10/evidence/preview").session(authenticated("GV001", "TEACHER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/mvc/withdrawals/10/evidence/preview").session(authenticated("STUDENT", "STUDENT")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/mvc/withdrawals/10/evidence/preview")).andExpect(status().is3xxRedirection());
        verify(duty, never()).loadWithdrawAttachment(eq(10L), eq("STUDENT"), anyBoolean());
    }

    @Test
    void invalidOrAnonymousReviewAndMissingCsrfNeverMutate() throws Exception {
        var officer = authenticated("khaothi", "EXAM_OFFICER");
        mvc.perform(post("/mvc/withdrawals/10/approve").session(officer).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/mvc/withdrawals/10/reject").session(officer).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/mvc/withdrawals/10/approve").session(officer).param("replacementInvigilatorId", "2"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/mvc/withdrawals/10/reject").with(csrf()).param("reason", "Missing"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").session(officer).with(csrf()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(duty);
    }

    @Test
    void evidenceUploadRoleAndCsrfMatrix() throws Exception {
        byte[] bytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        var file = new MockMultipartFile("file", "evidence.pdf", "application/pdf", bytes);
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").file(file)
                        .session(authenticated("admin", "ADMIN")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").file(file)
                        .session(authenticated("student", "STUDENT")).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").file(file)
                        .session(authenticated("teacher", "TEACHER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(duty);
        mvc.perform(multipart("/mvc/withdrawals/10/evidence").file(file)
                        .session(authenticated("khaothi", "EXAM_OFFICER")).with(csrf()))
                .andExpect(redirectedUrl("/mvc/withdrawals/10"));
        verify(duty).uploadWithdrawAttachment(eq(10L), eq("evidence.pdf"), aryEq(bytes), eq("khaothi"), eq(true));
    }
}
