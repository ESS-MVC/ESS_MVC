package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.CampusCatalogPolicy;
import com.ess.common.util.ExamDurationPolicy;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.service.SubjectService;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.NullNode;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@Controller
@RequestMapping(CatalogUi.PATH + "/subjects")
@RequiredArgsConstructor
public class SubjectCatalogController {
    private static final String BACK = "redirect:" + CatalogUi.PATH + "/subjects";
    private static final List<String> EXPLICIT_FORMATS =
            List.of("MULTIPLE_CHOICE", "ESSAY", "COMPUTER_PRACTICE", "ORAL");
    private static final List<String> ALL_FORMATS =
            java.util.stream.Stream.concat(EXPLICIT_FORMATS.stream(), java.util.stream.Stream.of("THEORY")).toList();
    private static final List<String> CAMPUS_ROOM_REQUIREMENTS = List.of("NONE", "LAB", "COMPUTER_ROOM");
    private static final List<String> SPECIAL_ROOMS = List.of("NONE", "LAB", "COMPUTER_ROOM", "SPECIAL_ROOM", "DRAWING");
    private static final Map<String, String> ROOM_LABELS = Map.of(
            "NONE", "Không yêu cầu riêng",
            "LAB", "Phòng thực hành",
            "COMPUTER_ROOM", "Phòng máy tính",
            "SPECIAL_ROOM", "Phòng chuyên biệt (yêu cầu cũ)",
            "DRAWING", "Phòng vẽ (yêu cầu cũ)");

    static List<String> formRoomRequirements(boolean existing) {
        return existing ? SPECIAL_ROOMS : CAMPUS_ROOM_REQUIREMENTS;
    }

    // Preserve unchanged legacy requirements; new campus records are strict.
    static boolean validNewRoomRequirement(String format, String requirement) {
        return CampusCatalogPolicy.validSubjectRoomPair(SubjectPolicy.parseExamFormat(format), requirement);
    }

    @ModelAttribute("roomRequirementLabels")
    Map<String, String> roomRequirementLabels() { return ROOM_LABELS; }

    private final SubjectService service;
    private final FacultyService faculties;

    @InitBinder("form")
    void restrict(WebDataBinder binder) {
        binder.setAllowedFields("subjectCode", "subjectName", "faculty", "examFormat", "specialRoomRequirement",
                "defaultDuration", "expectedStudents", "general");
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String list(@RequestParam(required = false) String faculty,
            @RequestParam(required = false) String examFormat,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page, Model model) {
        String search = keyword == null ? "" : keyword.trim();
        model.addAttribute("rows", search.isBlank()
                ? service.searchSubjectsPaged(faculty, examFormat, page, CatalogUi.PAGE_SIZE)
                : service.searchSubjectsPaged(faculty, examFormat, search, page, CatalogUi.PAGE_SIZE));
        model.addAttribute("keyword", search);
        model.addAttribute("faculties", faculties.getFaculties());
        model.addAttribute("formats", ALL_FORMATS);
        model.addAttribute("faculty", faculty);
        model.addAttribute("examFormat", examFormat);
        return CatalogUi.VIEW + "subjects";
    }

    @GetMapping("/new")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String createForm(Model model) {
        model.addAttribute("form", SubjectDTO.builder().defaultDuration(60).specialRoomRequirement("NONE").build());
        return form(null, "", model);
    }

    @GetMapping("/{id}/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String editForm(@PathVariable Long id, Model model) {
        SubjectDTO current = service.getAllSubjects().stream().filter(s -> Objects.equals(s.getId(), id))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy môn học."));
        model.addAttribute("form", current);
        if (!ExamDurationPolicy.allowed(current.getDefaultDuration())) {
            model.addAttribute("legacyDuration", current.getDefaultDuration());
        }
        return form(id, Objects.toString(current.getResponsibleDepartmentId(), ""), model);
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String create(@Valid @ModelAttribute("form") SubjectDTO dto, BindingResult errors,
            @RequestParam(required = false) String departmentId, Model model, HttpServletResponse response,
            RedirectAttributes flash) {
        return save(null, dto, errors, departmentId, "SET", model, response, flash);
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("form") SubjectDTO dto, BindingResult errors,
            @RequestParam(required = false) String departmentId,
            @RequestParam(defaultValue = "KEEP") String departmentAction, Model model, HttpServletResponse response,
            RedirectAttributes flash) {
        return save(id, dto, errors, departmentId, departmentAction, model, response, flash);
    }

    private String save(Long id, SubjectDTO dto, BindingResult errors, String departmentId, String departmentAction,
            Model model, HttpServletResponse response, RedirectAttributes flash) {
        model.addAttribute("departmentAction", departmentAction);
        if (id == null && !ExamDurationPolicy.allowed(dto.getDefaultDuration())) {
            errors.rejectValue("defaultDuration", "campusExamDuration", ExamDurationPolicy.ERROR);
        }
        if (!validNewRoomRequirement(dto.getExamFormat(), dto.getSpecialRoomRequirement())
                && (id == null || !unchangedLegacyRoomRequirement(id, dto))) {
            errors.rejectValue("specialRoomRequirement", "campusRoomRequirement",
                    "Chọn loại phòng phù hợp. Thi thực hành hoặc vấn đáp bắt buộc chọn phòng thực hành (LAB).");
        }
        if (!errors.hasErrors()) {
            try {
                applyDepartment(dto, id == null, departmentAction, departmentId);
                if (id == null) service.createSubject(dto); else service.updateSubject(id, dto);
                flash.addFlashAttribute("notice", id == null ? "Đã tạo môn học." : "Đã cập nhật môn học.");
                return BACK;
            } catch (BusinessException error) {
                response.setStatus(error.getCode());
                model.addAttribute("problem", error.getMessage());
                return form(id, departmentId, model);
            }
        }
        response.setStatus(400);
        return form(id, departmentId, model);
    }

    private boolean unchangedLegacyRoomRequirement(Long id, SubjectDTO dto) {
        return service.getAllSubjects().stream().filter(s -> Objects.equals(s.getId(), id))
                .anyMatch(s -> Objects.equals(s.getExamFormat(), dto.getExamFormat())
                        && Objects.equals(s.getSpecialRoomRequirement(), dto.getSpecialRoomRequirement()));
    }

    static void applyDepartment(SubjectDTO dto, boolean create, String action, String rawId) {
        switch (action) {
            case "KEEP" -> { /* Do not send the optional property to the service. */ }
            case "CLEAR" -> dto.readResponsibleDepartmentId(NullNode.getInstance());
            case "SET" -> {
                Long id = CatalogUi.optionalId(rawId);
                if (id == null && !create) throw new BusinessException("Nhập ID bộ môn hoặc chọn Xóa ID.");
                if (id != null) dto.readResponsibleDepartmentId(LongNode.valueOf(id));
            }
            default -> throw new BusinessException("Cách cập nhật ID bộ môn không hợp lệ.");
        }
    }

    private String form(Long id, String departmentId, Model model) {
        model.addAttribute("id", id);
        model.addAttribute("departmentId", departmentId);
        if (!model.containsAttribute("departmentAction")) model.addAttribute("departmentAction", "KEEP");
        model.addAttribute("faculties", faculties.getFaculties());
        var current = (SubjectDTO) model.getAttribute("form");
        model.addAttribute("durationOptions", ExamDurationPolicy.options());
        if (id != null && current != null && !ExamDurationPolicy.allowed(current.getDefaultDuration())
                && !model.containsAttribute("legacyDuration")) {
            // On failed updates, expose the old duration only if it still matches the stored row.
            service.getAllSubjects().stream().filter(subject -> Objects.equals(subject.getId(), id)
                    && Objects.equals(subject.getDefaultDuration(), current.getDefaultDuration()))
                    .findFirst().ifPresent(subject -> model.addAttribute("legacyDuration", subject.getDefaultDuration()));
        }
        model.addAttribute("formats", id != null && current != null && "THEORY".equals(current.getExamFormat())
                ? ALL_FORMATS : EXPLICIT_FORMATS);
        model.addAttribute("roomRequirements", formRoomRequirements(id != null));
        return CatalogUi.VIEW + "subject-form";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String remove(@PathVariable Long id, RedirectAttributes flash) {
        service.deleteSubject(id);
        flash.addFlashAttribute("notice", "Đã xóa môn học.");
        return BACK;
    }

    @GetMapping("/template")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public ResponseEntity<byte[]> template(@RequestParam(defaultValue = "true") boolean includeResponsibleDepartment) {
        return CatalogUi.download("mon_hoc_mau.xlsx", service.generateImportTemplate(includeResponsibleDepartment));
    }

    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String faculty,
            @RequestParam(required = false) String examFormat,
            @RequestParam(defaultValue = "true") boolean includeResponsibleDepartment) {
        return CatalogUi.download("danh_sach_mon_hoc.xlsx",
                service.exportSubjectsExcel(faculty, examFormat, includeResponsibleDepartment));
    }

    @GetMapping("/warnings")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String warnings(@RequestParam(required = false) String academicTerm,
            @RequestParam(required = false) Long scheduleId, Model model) {
        var scopes = service.resourceWarningScopes();
        var terms = scopes.stream().map(SubjectService.WarningScope::academicTerm)
                .filter(Objects::nonNull).distinct().toList();
        String term = academicTerm == null || academicTerm.isBlank() ? null : academicTerm;
        if ((term != null && !terms.contains(term)) || (scheduleId != null && (term == null || scheduleId <= 0))) {
            throw new BusinessException(400, "Kỳ thi và phiên bản lịch không hợp lệ hoặc không khớp.");
        }
        var versions = scopes.stream().filter(scope -> Objects.equals(term, scope.academicTerm())).toList();
        var selected = scheduleId == null ? null : versions.stream()
                .filter(scope -> scheduleId.equals(scope.id())).findFirst()
                .orElseThrow(() -> new BusinessException(400, "Kỳ thi và phiên bản lịch không hợp lệ hoặc không khớp."));
        model.addAttribute("terms", terms);
        model.addAttribute("versions", versions);
        model.addAttribute("academicTerm", term);
        model.addAttribute("scheduleId", scheduleId);
        model.addAttribute("selectedScope", selected);
        model.addAttribute("rows", selected == null ? List.of() : service.checkSpecialRoomShortages(term, scheduleId));
        return CatalogUi.VIEW + "subject-warnings";
    }
}
