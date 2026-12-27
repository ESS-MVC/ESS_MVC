package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.schedule.entity.ExamSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CompletableFuture;

/**
 * ESS-58: Dịch vụ gửi email thông báo tự động qua Spring Mail khi CBKT phê duyệt hoặc từ chối đơn đổi ca coi thi.
 * Lỗi gửi mail được bắt và ghi log rõ ràng, tuyệt đối KHÔNG làm rollback giao dịch hoán đổi trong CSDL.
 */
@Service
@Slf4j
public class WithdrawalEmailService {

    private final JavaMailSender mailSender;
    private final String fromAddress;

    @Autowired
    public WithdrawalEmailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${SMTP_FROM:${MAIL_FROM:no-reply@ess.qnu.edu.vn}}") String fromAddress) {
        this(mailSenderProvider.getIfAvailable(), fromAddress);
    }

    WithdrawalEmailService(JavaMailSender mailSender, String fromAddress) {
        this.mailSender = mailSender;
        this.fromAddress = fromAddress;
    }

    public void sendApprovalEmails(WithdrawRequest req, ExamSession session, Invigilator original, Invigilator replacement) {
        String subjectInfo = buildSessionSummary(session);
        if (original != null && original.getEmail() != null && !original.getEmail().isBlank()) {
            sendSafe(
                    original.getEmail(),
                    "[ESS] Đơn đổi ca coi thi #" + req.getId() + " đã được PHÊ DUYỆT",
                    "Kính gửi thầy/cô " + original.getFullName() + ",\n\n"
                            + "Đơn xin đổi ca coi thi #" + req.getId() + " cho " + subjectInfo + " đã được Phòng Khảo thí phê duyệt.\n"
                            + "Giảng viên thay thế: " + (replacement != null ? replacement.getFullName() : "N/A") + ".\n"
                            + "Trạng thái ca coi thi đã cập nhật thành Đã điều chỉnh (ADJUSTED).\n\nTrân trọng,\nHệ thống ESS."
            );
        }
        if (replacement != null && replacement.getEmail() != null && !replacement.getEmail().isBlank()) {
            sendSafe(
                    replacement.getEmail(),
                    "[ESS] Thông báo phân công coi thi thay thế (Đơn #" + req.getId() + ")",
                    "Kính gửi thầy/cô " + replacement.getFullName() + ",\n\n"
                            + "Thầy/cô đã được Phòng Khảo thí phân công coi thi thay thế cho giảng viên "
                            + (original != null ? original.getFullName() : "#" + req.getTeacherId())
                            + " tại " + subjectInfo + ".\n"
                            + "Vui lòng kiểm tra lại lịch coi thi cá nhân trên hệ thống ESS.\n\nTrân trọng,\nHệ thống ESS."
            );
        }
    }

    public void sendRejectionEmail(WithdrawRequest req, ExamSession session, Invigilator original, String reason) {
        if (original == null || original.getEmail() == null || original.getEmail().isBlank()) {
            return;
        }
        String subjectInfo = buildSessionSummary(session);
        sendSafe(
                original.getEmail(),
                "[ESS] Đơn đổi ca coi thi #" + req.getId() + " đã bị TỪ CHỐI",
                "Kính gửi thầy/cô " + original.getFullName() + ",\n\n"
                        + "Đơn xin đổi ca coi thi #" + req.getId() + " cho " + subjectInfo + " đã bị từ chối.\n"
                        + "Lý do từ chối: " + reason + "\n\nTrân trọng,\nHệ thống ESS."
        );
    }

    private void sendSafe(String to, String subject, String body) {
        if (mailSender == null) {
            log.warn("[ESS-58 Mail] JavaMailSender chưa được cấu hình, bỏ qua gửi email tới {} (subject={})", to, subject);
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    CompletableFuture.runAsync(() -> dispatchMail(to, subject, body));
                }
            });
            return;
        }
        dispatchMail(to, subject, body);
    }

    private void dispatchMail(String to, String subject, String body) {
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            log.info("[ESS-58 Mail] Đã gửi email thông báo thành công tới {} (subject={})", to, subject);
        } catch (Exception ex) {
            // Không rethrow để đảm bảo lỗi SMTP không bao giờ làm rollback giao dịch ACID hoán đổi lịch coi thi
            log.error("[ESS-58 Mail] Gửi email tới {} thất bại (giao dịch CSDL vẫn được giữ nguyên): {}", to, ex.getMessage(), ex);
        }
    }

    private String buildSessionSummary(ExamSession session) {
        if (session == null) {
            return "ca thi";
        }
        String subj = session.getSubject() != null ? session.getSubject().getSubjectName() : "N/A";
        String room = session.getRoom() != null ? session.getRoom().getRoomCode() : "N/A";
        String date = session.getExamDate() != null ? session.getExamDate().toString() : "N/A";
        return "môn " + subj + " (Phòng " + room + ", ngày " + date + ", Ca " + session.getTimeSlot() + ")";
    }
}

