package com.ess.mvc.catalog;

import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** Reuses the structural input scanner; separate from scheduling feasibility/preflight. */
@Controller
@RequestMapping(CatalogUi.PATH + "/validation")
@RequiredArgsConstructor
public class MasterDataValidationMvcController {
    private final DataValidationScannerService scanner;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String report(Model model) {
        return render(scanner.getLatestValidationReport(),model);
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String scan(Model model) {
        return render(scanner.validateAll(),model);
    }

    private String render(ValidationReportDTO report,Model model) {
        model.addAttribute("report",report);
        model.addAttribute("scanMessage",DataValidationScannerService.describe(report));
        return CatalogUi.VIEW+"validation";
    }
}
