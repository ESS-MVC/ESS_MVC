package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WithdrawalEmailServiceBranchTest {

    @Mock private JavaMailSender mailSender;
    private WithdrawalEmailService service;
    private final WithdrawRequest req = WithdrawRequest.builder().id(50L).teacherId(1L).build();

    @BeforeEach
    void setUp() {
        service = new WithdrawalEmailService(mailSender, "no-reply@ess.qnu.edu.vn");
    }

    @Test
    @DisplayName("ESS-56 Email: bỏ qua người gửi/người thay thế null hoặc email rỗng, vẫn gửi cho người còn lại")
    void sendApprovalEmails_SkipsMissingOrBlankEmails() {
        service.sendApprovalEmails(req, null, null, null);
        verifyNoInteractions(mailSender);

        Invigilator blank = Invigilator.builder().id(1L).fullName("A").email("  ").build();
        Invigilator repl = Invigilator.builder().id(2L).fullName("B").email("b@qnu.edu.vn").build();
        service.sendApprovalEmails(req, null, blank, repl);
        verify(mailSender, times(1)).send(any(SimpleMailMessage.class));

        Invigilator orig = Invigilator.builder().id(1L).fullName("A").email("a@qnu.edu.vn").build();
        Invigilator replNoMail = Invigilator.builder().id(2L).fullName("B").email(null).build();
        service.sendApprovalEmails(req, null, orig, replNoMail);
        verify(mailSender, times(2)).send(any(SimpleMailMessage.class));

        service.sendApprovalEmails(req, null, orig, blank);
        verify(mailSender, times(3)).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("ESS-56 Email: tóm tắt ca thi chịu được subject/room/date null và email bị từ chối bị bỏ qua")
    void buildSummaryBranches_AndRejectionSkips() {
        service.sendRejectionEmail(req, null, null, "Lý do");
        service.sendRejectionEmail(req, null, Invigilator.builder().id(1L).email(null).build(), "Lý do");
        service.sendRejectionEmail(req, null, Invigilator.builder().id(1L).email(" ").build(), "Lý do");
        verifyNoInteractions(mailSender);

        Invigilator orig = Invigilator.builder().id(1L).fullName("A").email("a@qnu.edu.vn").build();
        service.sendRejectionEmail(req, null, orig, "Lý do");
        service.sendRejectionEmail(req, ExamSession.builder().id(1L).timeSlot(1).build(), orig, "Lý do");
        service.sendRejectionEmail(req, ExamSession.builder().id(1L).timeSlot(1)
                .subject(Subject.builder().subjectName("Toán").build())
                .room(Room.builder().roomCode("B101").build())
                .examDate(LocalDate.of(2026, 12, 25)).build(), orig, "Lý do");
        verify(mailSender, times(3)).send(any(SimpleMailMessage.class));
        verify(mailSender, atLeastOnce()).send(argThat((SimpleMailMessage m) ->
                m.getText().contains("môn Toán") && m.getText().contains("B101") && m.getText().contains("2026-12-25")));
    }

    @Test
    @DisplayName("ESS-56 Email: không có JavaMailSender thì bỏ qua an toàn")
    void sendSafe_WithoutMailSender_IsNoop() {
        WithdrawalEmailService noMail = new WithdrawalEmailService((JavaMailSender) null, "no-reply@ess.qnu.edu.vn");
        Invigilator orig = Invigilator.builder().id(1L).fullName("A").email("a@qnu.edu.vn").build();
        assertDoesNotThrow(() -> noMail.sendRejectionEmail(req, null, orig, "Lý do"));
        assertDoesNotThrow(() -> noMail.sendApprovalEmails(req, null, orig,
                Invigilator.builder().id(2L).fullName("B").email("b@qnu.edu.vn").build()));
    }
}
