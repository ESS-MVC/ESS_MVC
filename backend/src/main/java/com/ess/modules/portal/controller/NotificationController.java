package com.ess.modules.portal.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.portal.dto.PublishEmailQueueSummaryDTO;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.service.EmailNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class NotificationController {

    private final EmailNotificationService emailNotificationService;

    @GetMapping("/publish-queue")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<PublishEmailQueueSummaryDTO>> getPublishEmailQueue() {
        return ResponseEntity.ok(ApiResponse.ok(
                emailNotificationService.getPublishQueueSummary(),
                "Lấy trạng thái hàng đợi email công bố lịch thi thành công."
        ));
    }

    @PostMapping("/publish-queue/retry-failed")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> retryFailedPublishEmails() {
        int retriedCount = emailNotificationService.retryFailedPublishEmails();
        return ResponseEntity.ok(ApiResponse.ok(
                Map.of("retriedCount", retriedCount),
                "Đã kích hoạt gửi lại " + retriedCount + " email thất bại."
        ));
    }

    @GetMapping("/reminders-24h")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Reminder24hSummaryDTO>> getReminder24hStats() {
        return ResponseEntity.ok(ApiResponse.ok(
                emailNotificationService.getReminder24hSummary(),
                "Lấy thống kê email nhắc lịch thi trước 24 giờ thành công."
        ));
    }

    @PostMapping("/reminders-24h/trigger")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Reminder24hSummaryDTO>> triggerManualReminder24h(
            @RequestParam(required = false) Long termId
    ) {
        Reminder24hSummaryDTO summary = emailNotificationService.triggerManual24hReminderScan(termId);
        return ResponseEntity.ok(ApiResponse.ok(
                summary,
                "Đã kích hoạt quét kiểm tra email nhắc lịch thi trước 24 giờ thành công."
        ));
    }
}
