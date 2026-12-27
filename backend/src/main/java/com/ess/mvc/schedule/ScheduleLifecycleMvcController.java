package com.ess.mvc.schedule;

import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/mvc/schedules")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleLifecycleMvcController {
    private final ScheduleLifecycleService lifecycle;
    private final ExamScheduleService schedules;

    @PostMapping("/{id}/submit")
    public String submit(@PathVariable Long id, Authentication actor, RedirectAttributes redirect) {
        lifecycle.submitForApproval(id, actor.getName());
        return matrix(id, "Đã gửi lịch thi chờ phê duyệt.", redirect);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasRole('ADMIN')")
    public String approve(@PathVariable Long id, Authentication actor, RedirectAttributes redirect) {
        lifecycle.approveSchedule(id, actor.getName());
        return matrix(id, "Đã phê duyệt lịch thi.", redirect);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public String publish(@PathVariable Long id, Authentication actor, RedirectAttributes redirect) {
        lifecycle.publishSchedule(id, actor.getName());
        return matrix(id, "Đã công bố và khóa lịch thi.", redirect);
    }

    @PostMapping("/{id}/return-to-draft")
    @PreAuthorize("hasRole('ADMIN')")
    public String returnToDraft(@PathVariable Long id, @RequestParam String reason, Authentication actor,
                                RedirectAttributes redirect) {
        lifecycle.returnToDraft(id, reason, actor.getName());
        return matrix(id, "Đã trả lịch thi về bản nháp.", redirect);
    }

    @PostMapping("/{id}/unlock-request")
    public String requestUnlock(@PathVariable Long id, @RequestParam String reason, Authentication actor,
                                RedirectAttributes redirect) {
        lifecycle.createUnlockRequest(id, actor.getName(), reason);
        return matrix(id, "Đã gửi yêu cầu mở khóa.", redirect);
    }

    @GetMapping("/unlock-requests")
    public String unlockRequests(@RequestParam(defaultValue = "PENDING") String status, Authentication actor, Model model) {
        model.addAttribute("requests", lifecycle.listUnlockRequests(status));
        model.addAttribute("status", status);
        model.addAttribute("admin", ScheduleWorkbenchController.hasRole(actor, "ADMIN"));
        return "mvc/schedule/unlock";
    }

    @PostMapping("/unlock-requests/{id}/review")
    @PreAuthorize("hasRole('ADMIN')")
    public String reviewUnlock(@PathVariable Long id, @RequestParam String decision,
                               @RequestParam(required = false) String note, Authentication actor,
                               RedirectAttributes redirect) {
        lifecycle.reviewUnlockRequest(id, decision, note, actor.getName());
        redirect.addFlashAttribute("notice", "Đã xử lý yêu cầu mở khóa.");
        return "redirect:/mvc/schedules/unlock-requests";
    }

    @PostMapping("/{id}/sessions/{sessionId}/delete")
    public String deleteSession(@PathVariable Long id, @PathVariable Long sessionId, RedirectAttributes redirect) {
        schedules.deleteSession(id, sessionId);
        return matrix(id, "Đã xóa ca thi khỏi bản nháp.", redirect);
    }

    private String matrix(Long id, String notice, RedirectAttributes redirect) {
        redirect.addAttribute("id", id);
        redirect.addFlashAttribute("notice", notice);
        return "redirect:/mvc/schedules/{id}/matrix";
    }
}
