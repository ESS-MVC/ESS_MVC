package com.ess.mvc.sections;

import com.ess.common.exception.BusinessException;
import com.ess.modules.section.CourseSectionService;
import com.ess.modules.section.SectionWorkbookService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/mvc/course-sections")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class CourseSectionsMvcController {
    private final CourseSectionService sections;
    private final SectionWorkbookService workbooks;

    @GetMapping
    public String index(@RequestParam(required=false) String termCode,Model model){
        model.addAttribute("sections",sections.list(termCode));model.addAttribute("termCode",termCode);
        return "mvc/sections/index";
    }
    @PostMapping
    public String create(@RequestParam String termCode,@RequestParam String subjectCode,@RequestParam String facultyCode,
            @RequestParam String courseClassCode,RedirectAttributes redirect){
        Long id=sections.create(new CourseSectionService.SectionKey(termCode,subjectCode,facultyCode,courseClassCode));
        return changed(id,redirect,"Đã tạo lớp học phần.");
    }
    @GetMapping("/{id}")
    public String details(@PathVariable Long id,Model model){
        model.addAttribute("section",sections.details(id));model.addAttribute("teachers",sections.teachers(id));
        model.addAttribute("roster",sections.roster(id));return "mvc/sections/detail";
    }
    @PostMapping("/{id}/active")
    public String activate(@PathVariable Long id,@RequestParam boolean active,RedirectAttributes redirect){
        sections.setActive(id,active);return changed(id,redirect,"Đã cập nhật trạng thái.");
    }
    @PostMapping("/{id}/teachers")
    public String assign(@PathVariable Long id,@RequestParam String teacherCode,RedirectAttributes redirect){
        sections.assignTeacher(id,teacherCode);return changed(id,redirect,"Đã cập nhật phân công.");
    }
    @PostMapping("/{id}/teachers/{teacherId}/remove")
    public String removeTeacher(@PathVariable Long id,@PathVariable Long teacherId,RedirectAttributes redirect){
        sections.removeTeacher(id,teacherId);return changed(id,redirect,"Đã bỏ phân công.");
    }
    @PostMapping("/{id}/roster")
    public String link(@PathVariable Long id,@RequestParam String studentCode,RedirectAttributes redirect){
        sections.linkEnrollment(id,studentCode);return changed(id,redirect,"Đã liên kết đăng ký đúng lớp.");
    }
    @PostMapping("/{id}/roster/{enrollmentId}/unlink")
    public String unlink(@PathVariable Long id,@PathVariable Long enrollmentId,RedirectAttributes redirect){
        sections.unlinkEnrollment(id,enrollmentId);return changed(id,redirect,"Đã bỏ liên kết lớp; đăng ký vẫn còn.");
    }
    @GetMapping("/classification")
    public String classify(@RequestParam(required=false) String studentCode,Model model){
        model.addAttribute("studentCode",studentCode);
        if(studentCode!=null&&!studentCode.isBlank())model.addAttribute("classification",sections.classification(studentCode));
        return "mvc/sections/classification";
    }
    @PostMapping("/classification")
    public String changeClassification(@RequestParam String studentCode,@RequestParam(required=false)String programCode,
            @RequestParam(required=false)String trackCode,RedirectAttributes redirect){
        sections.updateClassification(studentCode,programCode,trackCode);
        redirect.addAttribute("studentCode",studentCode);redirect.addFlashAttribute("success","Đã lưu ngành/hướng.");
        return "redirect:/mvc/course-sections/classification";
    }
    @GetMapping("/workbook")
    public String workbook(){return "mvc/sections/workbook";}
    @GetMapping("/workbook/template")
    public ResponseEntity<byte[]> template(){
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=course-sections.xlsx").body(workbooks.template());
    }
    @PostMapping(value="/workbook/preview",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public String preview(@RequestParam MultipartFile file,Model model,HttpServletResponse response){
        var receipt=workbooks.preview(file); if(!receipt.valid())response.setStatus(400);
        model.addAttribute("receipt",receipt);return "mvc/sections/workbook";
    }
    @PostMapping(value="/workbook/apply",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public String apply(@RequestParam MultipartFile file,@RequestParam String digest,RedirectAttributes redirect){
        var receipt=workbooks.apply(file,digest);
        redirect.addFlashAttribute("success","Đã xử lý "+receipt.teachings()+" dòng dạy, "+receipt.roster()+" dòng roster, "
                +receipt.classifications()+" dòng phân loại.");
        return "redirect:/mvc/course-sections";
    }
    @ExceptionHandler(BusinessException.class)
    public ModelAndView business(BusinessException e){
        var view=new ModelAndView("mvc/people/error");
        view.setStatus(HttpStatusCode.valueOf(e.getCode()));view.addObject("statusCode",e.getCode());
        view.addObject("error",e.getCode()>=500?"Hệ thống tạm thời chưa sẵn sàng.":e.getMessage());return view;
    }
    private String changed(Long id,RedirectAttributes redirect,String message){
        redirect.addFlashAttribute("success",message);return "redirect:/mvc/course-sections/"+id;
    }
}
