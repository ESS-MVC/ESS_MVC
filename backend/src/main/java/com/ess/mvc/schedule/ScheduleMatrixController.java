package com.ess.mvc.schedule;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.dto.*;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleEditPolicy;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.student.entity.Subject;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.beans.PropertyEditorSupport;
import java.time.LocalDate;
import java.util.*;

@Controller
@RequestMapping("/mvc/schedules")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleMatrixController {
    private final ExamScheduleService schedules;
    private final ScheduleEditPolicy editPolicy;
    @org.springframework.beans.factory.annotation.Autowired private ScheduleSnapshotPresentation snapshotPresentation;
    private final ScheduleMatrixReadService matrixRead;
    private static final Hc07DepartmentPolicy HC07 = new Hc07DepartmentPolicy();

    @InitBinder("drag")
    void bindMove(WebDataBinder binder) {
        binder.setAllowedFields("sessionId", "targetRoomId", "targetDate", "targetTimeSlot");
        binder.registerCustomEditor(LocalDate.class, new PropertyEditorSupport() {
            @Override public void setAsText(String value) {
                try {
                    setValue(value == null || value.isBlank() ? null : LocalDate.parse(value));
                } catch (java.time.format.DateTimeParseException e) {
                    throw new IllegalArgumentException("Ngày phải có định dạng YYYY-MM-DD.", e);
                }
            }
        });
    }

    @GetMapping("/{scheduleId}/matrix")
    public String matrix(@PathVariable Long scheduleId,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         @RequestParam(required = false) String building,
                         @RequestParam(required = false) String subject,
                         @RequestParam(required = false) Integer slot,
                         @RequestParam(required = false) Long focusSession,
                         @RequestParam(required = false) Long focusRoom,
                         Authentication actor, Model model) {
        return populate(scheduleId, date, building, subject, slot, focusSession, focusRoom, actor, model);
    }

    @PostMapping("/{scheduleId}/move")
    public String move(@PathVariable Long scheduleId, @Valid @ModelAttribute("drag") DragDropDTO move,
                       BindingResult errors, Authentication actor, Model model, HttpServletResponse response,
                       RedirectAttributes redirect) {
        if (!errors.hasErrors() && !belongsTo(scheduleId, move.getSessionId())) {
            response.setStatus(404);
            model.addAttribute("error", "Ca thi không thuộc phương án đã chọn.");
        } else if (errors.hasErrors()) {
            response.setStatus(400);
            model.addAttribute("error", "Vui lòng chọn ca thi, ngày, ca đích và phòng đích hợp lệ.");
        } else {
            try {
                DragDropResultDTO result = schedules.moveSession(move);
                if (result.isMoved()) {
                    redirect.addFlashAttribute("notice", result.getMessage());
                    redirect.addAttribute("scheduleId", scheduleId);
                    redirect.addAttribute("focusSession", move.getSessionId());
                    return "redirect:/mvc/schedules/{scheduleId}/matrix";
                }
                response.setStatus(409);
                addConflicts(model, result);
            } catch (BusinessException refused) {
                response.setStatus(refused.getCode());
                model.addAttribute("error", refused.getMessage());
            }
        }
        model.addAttribute("rejectedMove", !errors.hasErrors());
        return populate(scheduleId, null, null, null, null, move.getSessionId(), null, actor, model);
    }

    private boolean belongsTo(Long scheduleId, Long sessionId) {
        return matrixRead.belongsTo(scheduleId, sessionId);
    }

    /** One AJAX action for actual drag-and-drop; the standard form remains usable without JavaScript. */
    @PostMapping("/{scheduleId}/move-data")
    @ResponseBody
    public ResponseEntity<MoveReply> moveData(@PathVariable Long scheduleId,
                                               @Valid @ModelAttribute("drag") DragDropDTO move,
                                               BindingResult errors) {
        if (errors.hasErrors()) {
            return ResponseEntity.badRequest().body(new MoveReply(false, "Thông tin chuyển ca không hợp lệ.", List.of()));
        }
        // The service still locks and validates the actual parent.
        if (!belongsTo(scheduleId, move.getSessionId())) {
            return ResponseEntity.status(404).body(new MoveReply(false, "Ca thi không thuộc phương án đã chọn.", List.of()));
        }
        try {
            DragDropResultDTO result = schedules.moveSession(move);
            return ResponseEntity.status(result.isMoved() ? 200 : 409)
                    .body(new MoveReply(result.isMoved(), result.getMessage(), conflictViews(result.getConflicts())));
        } catch (BusinessException refused) {
            return ResponseEntity.status(refused.getCode())
                    .body(new MoveReply(false, refused.getMessage(), List.of()));
        }
    }

    private String populate(Long scheduleId, LocalDate date, String building, String subject, Integer slot,
                            Long focusSession, Long focusRoom, Authentication actor, Model model) {
        ScheduleMatrixDTO matrix = schedules.getScheduleMatrix(scheduleId);
        List<LocalDate> dates = matrix.getSlots().stream().map(MatrixSlotDTO::getExamDate).distinct().toList();
        // An exact session link must not be hidden by old building/subject/date filters.
        MatrixSessionDTO focus = focusSession == null ? null : matrix.getSessions().stream()
                .filter(s -> Objects.equals(s.getSessionId(), focusSession)).findFirst().orElse(null);
        if (focusSession != null && focus == null) model.addAttribute("focusMissing", true);
        final LocalDate picked = focus != null ? focus.getExamDate() : date == null && !dates.isEmpty() ? dates.getFirst() : date;
        final String pickedBuilding = focus == null ? building : null;
        final String pickedSubject = focus == null ? subject : null;
        final Integer pickedSlot = focus == null ? slot : Integer.valueOf(focus.getTimeSlot());
        List<MatrixRoomDTO> filteredRooms = matrix.getRooms().stream()
                .filter(r -> pickedBuilding == null || pickedBuilding.isBlank() || pickedBuilding.equals(r.getBuilding())).toList();
        List<MatrixSlotDTO> shownSlots = matrix.getSlots().stream()
                .filter(s -> Objects.equals(picked, s.getExamDate()))
                .filter(s -> pickedSlot == null || pickedSlot == s.getTimeSlot()).toList();
        var byCell = new HashMap<CellKey, List<MatrixSessionDTO>>();
        String needle = pickedSubject == null ? "" : pickedSubject.strip().toLowerCase(Locale.ROOT);
        for (MatrixSessionDTO s : matrix.getSessions()) {
            if (needle.isEmpty() || search(s.getSubjectCode(), needle) || search(s.getSubjectName(), needle)) {
                byCell.computeIfAbsent(new CellKey(s.getExamDate(), s.getTimeSlot(), s.getRoomId()), key -> new ArrayList<>()).add(s);
            }
        }
        List<Row> rows = shownSlots.stream().map(s -> new Row(s, filteredRooms.stream()
                .map(r -> new Cell(r.getRoomId(), byCell.getOrDefault(new CellKey(s.getExamDate(), s.getTimeSlot(),
                        r.getRoomId()), List.of()))).toList())).toList();
        var scope = snapshotPresentation == null ? null : snapshotPresentation.scheduleScopes(List.of(scheduleId)).get(scheduleId);
        model.addAttribute("scopeInfo", scope);
        model.addAttribute("sessionScopeById", scope == null || !scope.campus() ? Map.of()
                : snapshotPresentation.sessionScopes(scheduleId));
        model.addAttribute("matrix", matrix);
        model.addAttribute("dates", dates);
        model.addAttribute("selectedDate", picked);
        model.addAttribute("buildings", matrix.getRooms().stream().map(MatrixRoomDTO::getBuilding)
                .filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList());
        model.addAttribute("building", pickedBuilding);
        model.addAttribute("subject", pickedSubject);
        model.addAttribute("slot", pickedSlot);
        model.addAttribute("focusSession", focus == null ? null : focus.getSessionId());
        model.addAttribute("focusRoom", focus == null ? focusRoom : focus.getRoomId());
        model.addAttribute("staffingBySession", staffing(matrix.getSessions(), scope == null ? null : scope.policyVersion()));
        model.addAttribute("sessionIds", matrix.getSessions().stream().map(MatrixSessionDTO::getSessionId)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
        model.addAttribute("rooms", filteredRooms);
        model.addAttribute("rows", rows);
        model.addAttribute("editable", scope != null && scope.supported() && editPolicy.isEditable(matrix.getStatus(), matrix.isLocked()));
        model.addAttribute("admin", ScheduleWorkbenchController.hasRole(actor, "ADMIN"));
        model.addAttribute("officer", ScheduleWorkbenchController.hasRole(actor, "EXAM_OFFICER"));
        return "mvc/schedule/matrix";
    }

    private boolean search(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private void addConflicts(Model model, DragDropResultDTO result) {
        model.addAttribute("error", result.getMessage());
        model.addAttribute("conflicts", conflictViews(result.getConflicts()));
    }

    // Counts are presentation only, never substitute for the validator's HC-04/06/07 checks.
    private Map<Long, StaffingView> staffing(List<MatrixSessionDTO> sessions, Integer policyVersion) {
        List<Long> ids = sessions.stream().map(MatrixSessionDTO::getSubjectId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Subject> byId = matrixRead.subjectsById(ids);
        Map<Long, StaffingView> result = new HashMap<>();
        for (MatrixSessionDTO session : sessions) {
            Subject subject = byId.get(session.getSubjectId());
            result.put(session.getSessionId(), staffingView(session, subject, policyVersion));
        }
        return result;
    }

    static StaffingView staffingView(MatrixSessionDTO session, Subject subject, Integer policyVersion) {
        int listed = session.getInvigilators() == null ? 0 : session.getInvigilators().size();
        long assigned = session.getInvigilators() == null ? 0 : session.getInvigilators().stream()
                .filter(Objects::nonNull).map(MatrixInvigilatorDTO::getId).filter(Objects::nonNull).distinct().count();
        if (policyVersion == null || !ExamStaffingPolicy.isSupportedPolicyVersion(policyVersion))
            return new StaffingView(assigned, listed, null, "Chưa xác minh định biên",
                    policyVersion == null ? "Chưa đọc được chính sách đã lưu." : "V" + policyVersion + " · Chính sách chưa được hỗ trợ",
                    null, "Không thể kiểm tra định biên theo chính sách chưa được hỗ trợ.");
        if (subject == null || ExamStaffingPolicy.hasUnspecifiedFormat(subject))
            return new StaffingView(assigned, listed, null, "Chưa xác định hình thức thi",
                    "Chưa đủ dữ liệu để xác minh định biên.", null, null);
        String normalized = SubjectPolicy.parseExamFormat(subject.getExamFormat());
        String format = SubjectPolicy.isPracticalOrOral(subject) && (normalized == null || "THEORY".equals(normalized)) ? "Thực hành/vấn đáp (phân loại hiện hành)"
                : SubjectPolicy.displayExamFormat(normalized);
        int required = ExamStaffingPolicy.requiredProctors(subject, ExamStaffingPolicy.mcqProctorsForPolicyVersion(policyVersion));
        String rule = switch (normalized == null ? "" : normalized) {
            case "MULTIPLE_CHOICE" -> required + " giám thị";
            case "ESSAY" -> "2 giám thị khác bộ môn";
            default -> SubjectPolicy.isPracticalOrOral(subject) ? "2 giám thị thuộc bộ môn phụ trách" : "Theo quy tắc hiện hành";
        };
        var department = HC07.resolve(subject);
        Long departmentEligible = null;
        String departmentWarning = null;
        if (department.unresolved()) {
            departmentWarning = "Chưa xác minh bộ môn phụ trách (HC-07).";
        } else if (department.applies()) {
            var people = session.getInvigilators() == null ? List.<MatrixInvigilatorDTO>of() : session.getInvigilators();
            var matched = people.stream().filter(Objects::nonNull).filter(p -> p.getId() != null)
                    .map(p -> Invigilator.builder().id(p.getId()).departmentId(p.getDepartmentId()).build())
                    .filter(department::matches).toList();
            // Essay can retain at most one assigned proctor of each known department.
            departmentEligible = department.rule() == Hc07DepartmentPolicy.Rule.DIFFERENT_DEPARTMENTS
                    ? matched.stream().map(Invigilator::getDepartmentId).distinct().count()
                    : matched.stream().map(Invigilator::getId).distinct().count();
            if (departmentEligible < assigned)
                departmentWarning = "Bộ môn của giám thị đã bố trí không đủ hoặc chưa xác minh được theo HC-07.";
        }
        return new StaffingView(assigned, listed, required, format, rule,
                departmentEligible, departmentWarning);
    }

    static List<ConflictView> conflictViews(List<Conflict> conflicts) {
        if (conflicts == null) return List.of();
        return conflicts.stream().filter(Objects::nonNull).map(c -> new ConflictView(c.getConflictType(),
                conflictTitle(c.getConflictType()), c.getDescription(), c.isHardConstraint(),
                c.getSessionId1(), c.getSessionId2())).toList();
    }

    static String conflictTitle(String code) {
        return switch (code == null ? "" : code) {
            case "ROOM_DUPLICATE", "ROOM_OVERLAP", "ROOM_CONFLICT" -> "Trùng phòng thi";
            case "ROOM_CAPACITY_OVERFLOW", "ROOM_CAPACITY" -> "Vượt sức chứa phòng thi";
            case "STUDENT_TIME_CONFLICT", "STUDENT_OVERLAP" -> "Trùng lịch sinh viên";
            case "INVIGILATOR_DUPLICATE", "INVIGILATOR_OVERLAP" -> "Trùng lịch giám thị";
            case "INVIGILATOR_BUSY_TIME" -> "Giám thị đã báo bận";
            case "HC04_INVIGILATOR_COUNT", "INVIGILATOR_COUNT" -> "[HC-04] Sai số lượng giám thị";
            case "HC04_EXAM_FORMAT_UNSPECIFIED" -> "[HC-04] Chưa xác định hình thức thi";
            case "HC05_INVIGILATOR_QUOTA_EXCEEDED" -> "[HC-05] Vượt định mức giám thị";
            case "HC06_FACULTY_MISMATCH" -> "[HC-06] Không đúng khoa phụ trách";
            case "HC07_DEPARTMENT_MISMATCH", "PROCTOR_DEPARTMENT" -> "[HC-07] Không đúng quy tắc bộ môn";
            case "HC07_DEPARTMENT_UNRESOLVED" -> "[HC-07] Thiếu dữ liệu bộ môn phụ trách";
            case "SPECIAL_ROOM_MISMATCH", "LAB_ROOM_REQUIRED" -> "[HC-08] Phòng không đúng loại yêu cầu";
            case "ROOM_INACTIVE" -> "Phòng thi không hoạt động";
            case "HC09_INVALID_TIME_SLOT", "TIME_SLOT_INVALID" -> "[HC-09] Khung giờ không hợp lệ";
            case "TIMEFRAME_OUT_OF_RANGE" -> "Ngày nằm ngoài kỳ thi";
            case "TIMEFRAME_EXCLUDED_DATE" -> "Ngày thi đã bị loại trừ";
            case "TIMEFRAME_SLOT_DISABLED" -> "Ca thi không được phép sử dụng";
            case "SECTION_OR_INTERVAL" -> "Ràng buộc lớp học phần hoặc thời gian";
            default -> "Vi phạm ràng buộc xếp lịch";
        };
    }

    public record StaffingView(long assigned, int listed, Integer required, String format, String rule,
                               Long departmentEligible, String departmentWarning) {
        public boolean countMismatch() { return required != null && (assigned != required || listed != required); }
        public boolean hasWarning() { return countMismatch() || departmentWarning != null; }
        public long missing() {
            long eligible = departmentEligible == null ? assigned : departmentEligible;
            return required == null ? 0 : Math.max(0, required - eligible);
        }
    }
    /** IDs remain integral on the server, but are serialized as strings for exact browser navigation. */
    public record ConflictView(String conflictType, String title, String description, boolean hardConstraint,
                @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long sessionId1,
                @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long sessionId2) {}
    private record CellKey(LocalDate date, int slot, Long room) {}
    public record Row(MatrixSlotDTO slot, List<Cell> cells) {}
    public record Cell(Long roomId, List<MatrixSessionDTO> sessions) {}
    public record MoveReply(boolean moved, String message, List<ConflictView> conflicts) {}
}
