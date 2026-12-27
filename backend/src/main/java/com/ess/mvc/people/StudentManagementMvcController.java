package com.ess.mvc.people;

import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.StudentService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mvc/students")
@PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
public class StudentManagementMvcController {
    private final StudentService students;
    private final StudentFlagDetectionService flags;
    private final jakarta.validation.Validator validator;

    @ModelAttribute("enrollmentTypes")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER', 'STUDENT')")
    public EnrollmentType[] enrollmentTypes() { return EnrollmentType.values(); }

    @InitBinder("editForm")
    void bindEditForm(WebDataBinder binder) {
        // Route coordinates and scheduling/SBD fields are read-only. Populate from the current row server-side.
        binder.setAllowedFields("fullName", "classGroup", "major", "enrollmentType", "note");
    }

    @GetMapping
    public String index(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String semesterId, @RequestParam(required = false) EnrollmentType type,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            Authentication principal, Model model) {
        PeopleViews.requirePage(page, size);
        String needle = normalize(keyword);
        var filtered = students.getAllRegistrations().stream()
                .filter(row -> !StringUtils.hasText(semesterId)
                        || normalize(semesterId).equals(normalize(row.getSemesterId())))
                .filter(row -> type == null || type == row.getEnrollmentType())
                .filter(row -> needle.isEmpty() || contains(row.getMssv(), needle) || contains(row.getFullName(), needle)
                        || contains(row.getClassGroup(), needle) || contains(row.getSubjectCode(), needle)
                        || contains(row.getSubjectName(), needle) || contains(row.getFaculty(), needle))
                .toList();
        var pageable = PageRequest.of(page, size);
        int from = (int) Math.min(pageable.getOffset(), filtered.size());
        int to = (int) Math.min((long) from + size, filtered.size());
        model.addAttribute("rows", new PageImpl<>(filtered.subList(from, to), pageable, filtered.size()));
        model.addAttribute("keyword", keyword);
        model.addAttribute("semesterId", semesterId);
        model.addAttribute("type", type);
        model.addAttribute("officer", PeopleViews.hasRole(principal, "ROLE_EXAM_OFFICER"));
        return "mvc/people/students";
    }

    @GetMapping("/{mssv}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER') or (hasRole('STUDENT') and #mssv == authentication.name)")
    public String byStudent(@PathVariable("mssv") String mssv, Model model) {
        model.addAttribute("mssv", mssv);
        model.addAttribute("rows", students.getRegistrationsByMssv(mssv));
        return "mvc/people/student-detail";
    }

    @GetMapping("/{mssv}/entries/{source}/{id}/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String editForm(@PathVariable String mssv, @PathVariable String source, @PathVariable Long id,
            Model model) {
        StudentDTO row = findEntry(mssv, source, id);
        model.addAttribute("row", row);
        model.addAttribute("editForm", UpdateStudentRegistrationRequest.builder()
                .fullName(row.getFullName()).classGroup(row.getClassGroup()).major(row.getMajor())
                .enrollmentType(row.getEnrollmentType()).note(row.getNote()).build());
        return "mvc/people/student-edit";
    }

    @PostMapping("/{mssv}/entries/{source}/{id}/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String edit(@PathVariable String mssv, @PathVariable String source, @PathVariable Long id,
            @ModelAttribute("editForm") UpdateStudentRegistrationRequest form, BindingResult binding,
            Model model, HttpServletResponse response,
            RedirectAttributes redirect) {
        StudentDTO row = findEntry(mssv, source, id);
        // The original REST service protects the schedule transaction and authoritative SBD/seat.
        form.setMssv(row.getMssv());
        form.setSource(row.getSource());
        form.setRegistrationId(row.getRegistrationId());
        form.setEnrollmentId(row.getEnrollmentId());
        form.setSubjectCode(row.getSubjectCode());
        form.setSemesterId(row.getSemesterId());
        form.setScheduleId(row.getScheduleId());
        form.setSbd(null);
        form.setSeatNumber(null);
        // Bind first, then validate the complete request after trusted metadata is restored.
        validator.validate(form).forEach(error -> {
            String field = error.getPropertyPath().toString();
            if (!binding.hasFieldErrors(field)) binding.rejectValue(field, "invalid", error.getMessage());
        });
        if (binding.hasErrors()) PeopleViews.validationErrors(model, response, binding);
        else {
            try {
                students.updateRegistration(id, form);
                redirect.addFlashAttribute("success", "Đã cập nhật thông tin sinh viên dự thi.");
                return "redirect:/mvc/students";
            } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
        }
        model.addAttribute("row", row);
        return "mvc/people/student-edit";
    }

    @GetMapping("/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String importForm() { return "mvc/people/student-import"; }

    @PostMapping(value = "/import", params = "semesterId", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String importBySemester(@RequestParam("file") MultipartFile file, @RequestParam String semesterId,
            Model model, HttpServletResponse response, RedirectAttributes redirect) {
        try {
            String term = requireTerm(semesterId);
            StudentImportResultResponse result = students.importStudentsFromExcel(file, term);
            if (result.getFailedRows() == 0) {
                redirect.addFlashAttribute("success", "Đã nhập " + result.getImportedRows() + " dòng.");
                redirect.addAttribute("semesterId", term);
                return "redirect:/mvc/students";
            }
            response.setStatus(400);
            model.addAttribute("result", result);
        } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
        model.addAttribute("semesterId", semesterId);
        return "mvc/people/student-import";
    }

    @PostMapping(value = "/import", params = "!semesterId", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String importQuick(@RequestParam("file") MultipartFile file, Model model, HttpServletResponse response,
            RedirectAttributes redirect) {
        try {
            int count = students.importStudentsFromExcel(file);
            redirect.addFlashAttribute("success", "Đã nhập nhanh " + count + " dòng.");
            return "redirect:/mvc/students";
        } catch (BusinessException e) {
            PeopleViews.businessError(model, response, e);
            return "mvc/people/student-import";
        }
    }

    @GetMapping("/special-cases")
    public String specialCases(@RequestParam(required = false) String semesterId,
            @RequestParam(required = false) EnrollmentType type, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, Authentication principal, Model model) {
        PeopleViews.requirePage(page, size);
        model.addAttribute("semesterId", semesterId);
        model.addAttribute("type", type);
        model.addAttribute("size", size);
        model.addAttribute("officer", PeopleViews.hasRole(principal, "ROLE_EXAM_OFFICER"));
        if (StringUtils.hasText(semesterId)) {
            model.addAttribute("specialCases", flags.getSpecialCases(requireTerm(semesterId), type,
                    PageRequest.of(page, size)));
        }
        return "mvc/people/student-special-cases";
    }

    @PostMapping("/detect-flags")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String detect(@RequestParam String semesterId, RedirectAttributes redirect) {
        String term = requireTerm(semesterId);
        redirect.addFlashAttribute("summary", flags.detectAndFlagEnrollments(term));
        redirect.addAttribute("semesterId", term);
        return "redirect:/mvc/students/special-cases";
    }

    @PostMapping("/enrollments/{id}/flag")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String override(@PathVariable Long id, @RequestParam String semesterId,
            @Valid @ModelAttribute OverrideFlagRequest form, BindingResult binding, RedirectAttributes redirect) {
        String term = requireTerm(semesterId);
        if (binding.hasErrors()) throw new BusinessException("Dữ liệu phân loại đăng ký không hợp lệ.");
        // Only the enrollment ID and explicit override fields reach the original transactional service.
        flags.overrideFlag(id, form);
        redirect.addAttribute("semesterId", term);
        redirect.addFlashAttribute("success", "Đã lưu phân loại đăng ký.");
        return "redirect:/mvc/students/special-cases";
    }

    private StudentDTO findEntry(String mssv, String source, Long id) {
        return students.getRegistrationsByMssv(mssv).stream()
                .filter(row -> Objects.equals(source, row.getSource()) && Objects.equals(id, row.getId()))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đăng ký của sinh viên."));
    }

    private static boolean contains(String value, String needle) { return normalize(value).contains(needle); }
    private static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static String requireTerm(String semesterId) {
        if (!StringUtils.hasText(semesterId) || semesterId.strip().length() > 50) {
            throw new BusinessException("Mã học kỳ không hợp lệ.");
        }
        return semesterId.strip();
    }
}
