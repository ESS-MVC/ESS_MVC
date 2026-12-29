package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.StrictExcelHelper;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.LecturerService;
import com.fasterxml.jackson.databind.node.LongNode;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Controller
@RequestMapping(CatalogUi.PATH + "/lecturers")
@RequiredArgsConstructor
public class LecturerCatalogController {
    private static final String BACK = "redirect:" + CatalogUi.PATH + "/lecturers";
    private final LecturerService service;
    private final FacultyService faculties;
    private final LecturerExcelImportService excel;

    @InitBinder("form")
    void restrict(WebDataBinder binder) {
        binder.setAllowedFields("teacherCode", "fullName", "email", "phone", "maxDutySlots", "facultyId", "active");
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String list(@RequestParam(required = false) Long facultyId,
            @RequestParam(required = false) String departmentId, @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String keyword, @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("rows", service.searchLecturers(facultyId, CatalogUi.optionalId(departmentId), active,
                keyword, page, CatalogUi.PAGE_SIZE));
        var facultyList = faculties.getFaculties();
        model.addAttribute("faculties", facultyList);
        model.addAttribute("facultyNames", facultyList.stream().collect(java.util.stream.Collectors.toMap(
                com.ess.modules.lecturer.dto.FacultyDTO::getId, com.ess.modules.lecturer.dto.FacultyDTO::getName)));
        model.addAttribute("facultyId", facultyId);
        model.addAttribute("departmentId", departmentId);
        model.addAttribute("active", active);
        model.addAttribute("keyword", keyword);
        return CatalogUi.VIEW + "lecturers";
    }

    @GetMapping("/new")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String createForm(Model model) {
        model.addAttribute("form", LecturerDTO.builder().isActive(true).maxDutySlots(8).build());
        return form(null, "", model);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String detail(@PathVariable Long id, Model model) {
        LecturerDTO dto = service.getLecturerById(id);
        String facultyLabel = faculties.getFaculties().stream()
                .filter(f -> Objects.equals(f.getId(), dto.getFacultyId()))
                .map(com.ess.modules.lecturer.dto.FacultyDTO::getName)
                .findFirst().orElse(Objects.toString(dto.getFacultyId(), "—"));
        model.addAttribute("form", dto);
        model.addAttribute("id", id);
        model.addAttribute("readOnly", true);
        model.addAttribute("facultyLabel", facultyLabel);
        return CatalogUi.VIEW + "lecturer-form";
    }

    @GetMapping("/{id}/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String editForm(@PathVariable Long id, Model model) {
        LecturerDTO dto = service.getLecturerById(id);
        model.addAttribute("form", dto);
        return form(id, Objects.toString(dto.getDepartmentIdExact(), ""), model);
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String create(@Valid @ModelAttribute("form") LecturerDTO dto, BindingResult errors,
            @RequestParam(required = false) String departmentId, Model model, HttpServletResponse response,
            RedirectAttributes flash) {
        return save(null, dto, errors, departmentId, model, response, flash);
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("form") LecturerDTO dto, BindingResult errors,
            @RequestParam(required = false) String departmentId, Model model, HttpServletResponse response,
            RedirectAttributes flash) {
        return save(id, dto, errors, departmentId, model, response, flash);
    }

    private String save(Long id, LecturerDTO dto, BindingResult errors, String departmentId, Model model,
            HttpServletResponse response, RedirectAttributes flash) {
        if (!errors.hasErrors()) {
            try {
                Long exact = CatalogUi.optionalId(departmentId);
                if (exact != null) dto.readDepartmentId(LongNode.valueOf(exact));
                if (id == null) service.createLecturer(dto); else service.updateLecturer(id, dto);
                flash.addFlashAttribute("notice", id == null ? "Đã tạo giảng viên." : "Đã cập nhật giảng viên.");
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

    private String form(Long id, String departmentId, Model model) {
        model.addAttribute("id", id);
        model.addAttribute("departmentId", departmentId);
        model.addAttribute("faculties", faculties.getFaculties());
        model.addAttribute("readOnly", false);
        return CatalogUi.VIEW + "lecturer-form";
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String deactivate(@PathVariable Long id, RedirectAttributes flash) {
        service.deactivateLecturer(id);
        flash.addFlashAttribute("notice", "Đã ngừng phân công giảng viên.");
        return BACK;
    }

    @PostMapping("/{id}/quota")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String quota(@PathVariable Long id, @RequestParam int quota, RedirectAttributes flash) {
        try {
            service.configureDutyQuota(id, quota);
            flash.addFlashAttribute("notice", "Đã cập nhật định mức coi thi.");
        } catch (BusinessException error) { CatalogUi.flashBusinessError(flash, error); }
        return BACK;
    }

    @GetMapping("/template")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public ResponseEntity<byte[]> template(@RequestParam(defaultValue = "true") boolean includeDepartment) {
        return CatalogUi.download("giang_vien_mau.xlsx", includeDepartment ? extendedTemplate() : excel.generateTemplate());
    }

    static byte[] extendedTemplate() {
        var headers = new ArrayList<>(LecturerExcelImportService.REQUIRED_HEADERS);
        headers.add(LecturerExcelImportService.COL_DEPARTMENT_ID);
        return StrictExcelHelper.buildTemplateBytes("GiangVien", headers,
                List.of("GV101", "Giảng viên mẫu", "Công nghệ Thông tin", "gvmau@qnu.edu.vn", "0912345678", "8", "101"));
    }
}
