package com.ess.modules.lecturer.controller;

import com.ess.modules.lecturer.dto.WithdrawalApprovalItemDTO;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import com.ess.mvc.portal.WithdrawalReviewMvcController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WithdrawalApprovalControllerBranchTest {
    @Mock private InvigilatorDutyService duty;
    private WithdrawalReviewMvcController controller;

    @BeforeEach void setUp() { controller = new WithdrawalReviewMvcController(duty); }

    private Authentication auth(String... roles) {
        return new UsernamePasswordAuthenticationToken("actor", "", Arrays.stream(roles)
                .map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    void approveAndReject_UseActualAuthenticatedReviewerAndFlash() {
        var actor = auth("ROLE_EXAM_OFFICER");
        var flash = new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/withdrawals", controller.approve(11L, 2L, actor, flash));
        verify(duty).approveWithdrawRequest(11L, 2L, "actor");
        assertTrue(flash.getFlashAttributes().containsKey("success"));
        assertEquals("redirect:/mvc/withdrawals", controller.reject(11L, "Thiếu", actor, flash));
        verify(duty).rejectWithdrawRequest(11L, "Thiếu", "actor");
    }

    @Test
    void uploadAndPreview_PreserveExactBytesAndPrivilegeBranches() throws Exception {
        byte[] bytes = "%PDF-1.4".getBytes(StandardCharsets.UTF_8);
        var file = new MockMultipartFile("file", "a.pdf", "application/pdf", bytes);
        var flash = new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/teacher/withdrawals", controller.uploadDraftEvidence(10L, file,
                auth("ROLE_TEACHER"), flash));
        verify(duty).uploadWithdrawAttachment(eq(10L), eq("a.pdf"), aryEq(bytes), eq("actor"), eq(false));

        assertEquals("redirect:/mvc/withdrawals/10", controller.uploadDraftEvidence(10L, file,
                auth("ROLE_EXAM_OFFICER"), flash));
        verify(duty).uploadWithdrawAttachment(eq(10L), eq("a.pdf"), aryEq(bytes), eq("actor"), eq(true));

        when(duty.loadWithdrawAttachment(eq(20L), anyString(), anyBoolean()))
                .thenReturn(new InvigilatorDutyService.AttachmentContent(bytes, "application/pdf", "a.pdf"));
        var personal = controller.evidence(20L, auth("ROLE_TEACHER"));
        assertEquals("application/pdf", personal.getHeaders().getContentType().toString());
        assertArrayEquals(bytes, personal.getBody());
        assertEquals("no-store", personal.getHeaders().getCacheControl());
        verify(duty).loadWithdrawAttachment(20L, "actor", false);
        controller.evidence(20L, auth("ROLE_ADMIN"));
        verify(duty).loadWithdrawAttachment(20L, "actor", true);
        controller.evidence(20L, auth("ROLE_EXAM_OFFICER"));
        verify(duty, times(2)).loadWithdrawAttachment(20L, "actor", true);
    }

    @Test
    void list_DelegatesWithNullsAndPrivatePage() {
        when(duty.listWithdrawRequestsForReview(null, "ALL", null)).thenReturn(List.of());
        var model = new ExtendedModelMap();
        var response = new MockHttpServletResponse();
        assertEquals("mvc/portal/review-list", controller.list(null, "ALL", null, model, response));
        verify(duty).listWithdrawRequestsForReview(null, "ALL", null);
        assertEquals(List.of(), model.get("requests"));
        assertEquals("no-store", response.getHeader("Cache-Control"));
    }

    @Test
    void pendingPeerDetailDoesNotOfferReplacementApproval() {
        var item = WithdrawalApprovalItemDTO.builder().id(11L).status("PENDING_PEER").build();
        when(duty.listWithdrawRequestsForReview(null,"ALL",null)).thenReturn(List.of(item));
        var model = new ExtendedModelMap();
        assertEquals("mvc/portal/review-detail", controller.detail(11L, auth("ROLE_EXAM_OFFICER"),
                model, new MockHttpServletResponse()));
        assertEquals(item, model.get("requestItem"));
        assertFalse(model.containsAttribute("replacements"));
        verify(duty, never()).getEligibleReplacements(anyLong());
    }
}
