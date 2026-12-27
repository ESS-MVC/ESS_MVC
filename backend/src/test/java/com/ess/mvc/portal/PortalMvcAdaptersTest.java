package com.ess.mvc.portal;

import com.ess.modules.lecturer.controller.TeacherPortalController;
import com.ess.modules.lecturer.service.InvigilatorDutyService;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import com.ess.modules.lecturer.service.TeacherWithdrawalPortalService;
import com.ess.modules.student.controller.StudentPortalController;
import com.ess.modules.student.service.StudentPortalService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PortalMvcAdaptersTest {
    @Test
    void personalExamsUseAuthenticatedStudentAndNeverCachePage() {
        var service = mock(StudentPortalService.class);
        var controller = new StudentPortalMvcController(service, mock(StudentPortalController.class));
        var actor = new UsernamePasswordAuthenticationToken("TEST-STUDENT", "", List.of());
        var model = new ExtendedModelMap();
        var response = new MockHttpServletResponse();

        assertThat(controller.exams(actor, "HK1", "B01", "2027-01-06", 1, "MH01", "P1", "CNTT", model, response))
                .isEqualTo("mvc/portal/student-exams");
        verify(service).getMyExamSchedule("TEST-STUDENT", "HK1", "B01", "2027-01-06", 1, "MH01", "P1", "CNTT");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void teacherSubmissionUsesPrincipalAndForwardsEvidenceToExistingService() {
        var withdrawal = mock(TeacherWithdrawalPortalService.class);
        var controller = new TeacherPortalMvcController(mock(TeacherDutyPortalService.class), withdrawal,
                mock(TeacherPortalController.class));
        var actor = new UsernamePasswordAuthenticationToken("GV01", "", List.of());
        var evidence = new MockMultipartFile("evidence", "example.pdf", "application/pdf", new byte[0]);

        assertThat(controller.submit(actor, 3L, "Lý do", "GV02", evidence, new RedirectAttributesModelMap()))
                .isEqualTo("redirect:/mvc/teacher/withdrawals");
        verify(withdrawal).submitWithdrawalRequest("GV01", 3L, "Lý do", "GV02", evidence);
    }

    @Test
    void officerApprovalUsesAuthenticatedReviewerAndExistingOneWayService() {
        var service = mock(InvigilatorDutyService.class);
        var controller = new WithdrawalReviewMvcController(service);
        var actor = new UsernamePasswordAuthenticationToken("cbkt-test", "", List.of());
        var flash = new RedirectAttributesModelMap();

        assertThat(controller.approve(1L, 12L, actor, flash)).isEqualTo("redirect:/mvc/withdrawals");
        verify(service).approveWithdrawRequest(1L, 12L, "cbkt-test");
        assertThat(flash.getFlashAttributes()).containsKey("success");
    }
}
