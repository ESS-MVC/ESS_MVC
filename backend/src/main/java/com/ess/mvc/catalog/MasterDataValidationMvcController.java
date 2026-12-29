package com.ess.mvc.catalog;

import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import com.ess.modules.room.service.InlineEditService;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;
import java.util.Set;

/** Reuses the structural input scanner; separate from scheduling feasibility/preflight. */
@Controller
@RequestMapping(CatalogUi.PATH + "/validation")
@RequiredArgsConstructor
public class MasterDataValidationMvcController {
    private final DataValidationScannerService scanner;
    private final InlineEditService inlineEdit;
    private static final String REPAIR_PATH = CatalogUi.PATH + "/validation/repair";
    private static final Map<String, Set<String>> REPAIR_FIELDS = Map.of(
            "ROOM", Set.of("capacity", "floor", "roomType"),
            "SUBJECT", Set.of("subjectName", "defaultDuration"),
            "STUDENT", Set.of("fullName"),
            "INVIGILATOR", Set.of("fullName", "maxDutySlots"));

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

    @GetMapping("/repair")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String repair(Model model) {
        model.addAttribute("repairMode", true);
        model.addAttribute("repairReport", inlineEdit.scanMasterData());
        model.addAttribute("repairFields", REPAIR_FIELDS);
        return CatalogUi.VIEW + "validation";
    }

    @PostMapping("/inline-edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String edit(@RequestParam String entityType, @RequestParam Long entityId,
            @RequestParam String fieldName, @RequestParam String newValue, RedirectAttributes flash) {
        // Repair forms cannot rename identifiers or invoke unlisted properties.
        int maxLength = "fullName".equals(fieldName) ? ("STUDENT".equals(entityType) ? 100 : 150) : 255;
        if (entityId == null || entityId <= 0 || entityType == null || fieldName == null
                || !REPAIR_FIELDS.getOrDefault(entityType, Set.of()).contains(fieldName)
                || newValue == null || newValue.length() > maxLength) {
            flash.addFlashAttribute("problem", "Trường dữ liệu không được sửa tại đây hoặc giá trị không hợp lệ.");
            return "redirect:" + REPAIR_PATH;
        }
        try {
            var result = inlineEdit.applyInlineEdit(InlineEditDTO.builder().entityType(entityType)
                    .entityId(entityId).fieldName(fieldName).newValue(newValue).build());
            flash.addFlashAttribute(result.isValid() ? "notice" : "problem", result.getMessage());
        } catch (BusinessException error) {
            CatalogUi.flashBusinessError(flash, error);
        }
        return "redirect:" + REPAIR_PATH;
    }

    @PostMapping("/confirm-clean")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String confirm(RedirectAttributes flash) {
        try {
            var result = inlineEdit.confirmClean();
            flash.addFlashAttribute(result.isConfirmed() ? "notice" : "problem", result.getMessage());
        } catch (BusinessException error) {
            CatalogUi.flashBusinessError(flash, error);
        }
        return "redirect:" + REPAIR_PATH;
    }

    private String render(ValidationReportDTO report,Model model) {
        model.addAttribute("repairMode", false);
        model.addAttribute("report",report);
        model.addAttribute("scanMessage",DataValidationScannerService.describe(report));
        return CatalogUi.VIEW+"validation";
    }
}
