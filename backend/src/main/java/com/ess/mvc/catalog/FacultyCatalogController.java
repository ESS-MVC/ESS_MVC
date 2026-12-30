package com.ess.mvc.catalog;

import com.ess.modules.lecturer.service.FacultyService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@RequiredArgsConstructor
public class FacultyCatalogController {
    private final FacultyService faculties;

    @GetMapping(CatalogUi.PATH + "/faculties")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public String list(Model model) {
        model.addAttribute("rows", faculties.getFaculties());
        return CatalogUi.VIEW + "faculties";
    }
}
