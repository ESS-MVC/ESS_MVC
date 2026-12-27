package com.ess.mvc.schedule;

import com.ess.modules.schedule.dto.MasterScheduleExportFilter;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleEditPolicy;
import com.ess.modules.schedule.service.ScheduleExportService;
import com.ess.modules.schedule.service.SeatingRollCallService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import static com.ess.mvc.schedule.ScheduleDownloadResponses.pdf;
import static com.ess.mvc.schedule.ScheduleDownloadResponses.download;

@Controller
@RequestMapping("/mvc/schedules")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleSeatingMvcController {
    private final ExamScheduleService schedules;
    private final ScheduleEditPolicy editPolicy;
    private final SeatingRollCallService seating;
    private final ScheduleExportService exports;

    @GetMapping("/{id}/rooms/{roomId}/seating")
    public String roomSeating(@PathVariable Long id, @PathVariable Long roomId,
                              @RequestParam(required = false) Long sessionId, Authentication actor, Model model) {
        var matrix = schedules.getScheduleMatrix(id);
        model.addAttribute("roster", seating.previewSeatingForScheduleRoom(id, roomId, sessionId));
        model.addAttribute("schedule", matrix);
        model.addAttribute("roomId", roomId);
        model.addAttribute("sessionId", sessionId);
        model.addAttribute("canSeat", ScheduleWorkbenchController.hasRole(actor, "EXAM_OFFICER")
                && editPolicy.isEditable(matrix.getStatus(), matrix.isLocked()));
        return "mvc/schedule/seating";
    }

    @PostMapping("/{id}/rooms/{roomId}/seating")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String createRoomSeating(@PathVariable Long id, @PathVariable Long roomId,
                                    @RequestParam(required = false) Long sessionId, RedirectAttributes redirect) {
        seating.generateSeatingForScheduleRoom(id, roomId, sessionId);
        redirect.addFlashAttribute("notice", "Đã sắp xếp thí sinh và cấp SBD.");
        redirect.addAttribute("id", id);
        redirect.addAttribute("roomId", roomId);
        if (sessionId != null) redirect.addAttribute("sessionId", sessionId);
        return "redirect:/mvc/schedules/{id}/rooms/{roomId}/seating";
    }

    @GetMapping("/sessions/{sessionId}/students")
    public String sessionStudents(@PathVariable Long sessionId, Authentication actor, Model model) {
        model.addAttribute("roster", seating.previewSessionStudents(sessionId));
        model.addAttribute("sessionId", sessionId);
        model.addAttribute("canSeat", false);
        return "mvc/schedule/seating";
    }

    @PostMapping("/sessions/{sessionId}/auto-sort")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String autoSort(@PathVariable Long sessionId, RedirectAttributes redirect) {
        seating.autoSortAndGenerateSbd(sessionId);
        redirect.addFlashAttribute("notice", "Đã cấp SBD theo thứ tự A–Z tiếng Việt.");
        redirect.addAttribute("sessionId", sessionId);
        return "redirect:/mvc/schedules/sessions/{sessionId}/students";
    }

        // Existing attendance export may assign missing SBD. MVC session requests therefore require POST + CSRF.
    @PostMapping("/{id}/rooms/{roomId}/attendance")
    public ResponseEntity<byte[]> roomAttendance(@PathVariable Long id, @PathVariable Long roomId,
            @RequestParam(required = false) Long sessionId, @RequestParam(defaultValue = "xlsx") String format) {
        boolean pdf = pdf(format);
        byte[] data = sessionId == null
                ? (pdf ? seating.exportRoomAttendancePDF(id, roomId) : seating.exportRoomAttendanceExcel(id, roomId))
                : (pdf ? seating.exportRoomAttendancePDF(id, roomId, sessionId)
                    : seating.exportRoomAttendanceExcel(id, roomId, sessionId));
        return download(data, "bang-diem-danh-phong-" + roomId, pdf);
    }

    @PostMapping("/sessions/{sessionId}/attendance")
    public ResponseEntity<byte[]> sessionAttendance(@PathVariable Long sessionId,
                                        @RequestParam(defaultValue = "pdf") String format) {
        boolean pdf = pdf(format);
        return download(pdf ? seating.exportRollCallPDF(sessionId) : seating.exportRollCallExcel(sessionId),
                "bang-diem-danh-ca-" + sessionId, pdf);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
            @RequestParam(defaultValue = "xlsx") String format,
            @RequestParam(required = false) String faculty, @RequestParam(required = false) String department,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate examDate,
            @RequestParam(required = false) Integer timeSlot, @RequestParam(required = false) String subject) {
        boolean pdf = pdf(format);
        var filter = MasterScheduleExportFilter.builder().faculty(faculty).department(department)
                .examDate(examDate).timeSlot(timeSlot).subjectKeyword(subject).build();
        return download(pdf ? exports.exportMasterSchedulePdf(id, filter)
                : exports.exportMasterScheduleExcel(id, filter), "lich-thi-tong-the-" + id, pdf);
    }

}
