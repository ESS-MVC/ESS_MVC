package com.ess.mvc.schedule;

import com.ess.modules.constraint.service.CurrentSoftPenaltyReportService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.List;

/** Recompute and display the current score without modifying the saved schedule. */
@Controller
@RequestMapping("/mvc/schedules")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleSoftPenaltyMvcController {
    private final CurrentSoftPenaltyReportService service;

    @GetMapping("/{scheduleId}/soft-penalties")
    public String report(@PathVariable Long scheduleId, Model model, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("scheduleId", scheduleId);
        model.addAttribute("soft", service.report(List.of(scheduleId)));
        return "mvc/schedule/soft-penalties";
    }
}
