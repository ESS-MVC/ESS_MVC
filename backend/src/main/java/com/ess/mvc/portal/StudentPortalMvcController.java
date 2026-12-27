package com.ess.mvc.portal;

import com.ess.modules.student.controller.StudentPortalController;
import com.ess.modules.student.service.StudentPortalService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mvc/student")
public class StudentPortalMvcController {
    private final StudentPortalService service;
    private final StudentPortalController exports;

    @GetMapping({"", "/"})
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public String exams(Authentication actor,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) Integer slot,
            @RequestParam(required = false) String subject,
            @RequestParam(required = false) String room,
            @RequestParam(required = false) String faculty,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("exams", service.getMyExamSchedule(actor.getName(), semester,
                batch, date, slot, subject, room, faculty));
        model.addAttribute("studentCode", actor.getName());
        model.addAttribute("lookup", false);
        return "mvc/portal/student-exams";
    }

    @GetMapping("/profile")
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public String profile(Authentication actor, Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("profile", service.getMyProfile(actor.getName()));
        return "mvc/portal/student-profile";
    }

    @GetMapping("/lookup")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)")
    public String lookup(@RequestParam(required = false) String mssv,
            Model model, HttpServletResponse response) {
        PortalResponses.privatePage(response);
        model.addAttribute("lookup", true);
        if (mssv != null && !mssv.isBlank()) {
            model.addAttribute("studentCode", mssv.trim());
            model.addAttribute("exams", service.lookupExamScheduleByMssv(mssv.trim()));
        }
        return "mvc/portal/student-exams";
    }

    @GetMapping("/export.xlsx")
    @PreAuthorize("hasAnyRole('STUDENT', 'ADMIN')")
    public ResponseEntity<byte[]> excel(Authentication actor) {
        return PortalResponses.privateFile(exports.exportMyExamsExcel(actor));
    }

    @GetMapping("/export.pdf")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and (#mssv == null or #mssv.isBlank() or #mssv == authentication.name))")
    public ResponseEntity<byte[]> pdf(Authentication actor, @RequestParam(required = false) String mssv) {
        return PortalResponses.privateFile(exports.exportMyExamsPdf(actor, mssv));
    }
}
