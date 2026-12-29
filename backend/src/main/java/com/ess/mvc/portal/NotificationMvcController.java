package com.ess.mvc.portal;

import com.ess.modules.portal.service.EmailNotificationService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mvc/notifications")
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class NotificationMvcController {
    private final EmailNotificationService notifications;

    @GetMapping({"", "/"})
    public String overview(Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("queue", notifications.getPublishQueueSummary());
        model.addAttribute("reminders", notifications.getReminder24hSummary());
        return "mvc/portal/notifications";
    }

    @PostMapping("/publish-queue/retry-failed")
    public String retry(RedirectAttributes redirect) {
        int requested = notifications.retryFailedPublishEmails();
        redirect.addFlashAttribute("success", "Đã yêu cầu gửi lại " + requested + " email.");
        return "redirect:/mvc/notifications";
    }

    @PostMapping("/reminders-24h/trigger")
    public String trigger(@RequestParam(required = false) String scheduleId, RedirectAttributes redirect) {
        Long id = null;
        if (scheduleId != null && !scheduleId.isBlank()) {
            try {
                if (!scheduleId.strip().matches("[0-9]{1,19}")) throw new NumberFormatException();
                id = Long.valueOf(scheduleId.strip());
                if (id <= 0) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                redirect.addFlashAttribute("error", "Mã lịch thi phải là số nguyên dương hợp lệ.");
                return "redirect:/mvc/notifications";
            }
        }
        // The existing notification service accepts a schedule ID, not an academic-term ID.
        var summary = notifications.triggerManual24hReminderScan(id);
        redirect.addFlashAttribute("success", "Đã quét nhắc lịch thi. Số email đã gửi: " + summary.getSentCount());
        return "redirect:/mvc/notifications";
    }
}
