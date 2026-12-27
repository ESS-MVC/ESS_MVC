package com.ess.mvc.schedule;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.dto.ExamSlotConfigDTO;
import com.ess.modules.constraint.dto.SubjectClusterItemDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.solver.optimizer.SubjectClusteringService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.beans.PropertyEditorSupport;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Controller
@RequestMapping("/mvc/constraints")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleConstraintMvcController {
    private static final List<String> SC_CODES = List.of("SC-01", "SC-02", "SC-03", "SC-04", "SC-05", "SC-06");
    private final ConstraintConfigService constraints;
    private final ExamTimeframeService timeframe;
    private final SubjectClusteringService clustering;
    @org.springframework.beans.factory.annotation.Value("${app.section-policy.enabled:false}") private boolean sectionPolicy;

    @InitBinder("timeframe")
    void bindTimeframe(WebDataBinder binder) {
        binder.setAllowedFields("startDate", "endDate", "requiredSlots", "slots[*].slotNumber",
                "slots[*].label", "slots[*].startTime", "slots[*].durationMinutes", "slots[*].bufferMinutes",
                "slots[*].enabled");
        binder.setAutoGrowCollectionLimit(4);
        binder.registerCustomEditor(LocalDate.class, new PropertyEditorSupport() {
            @Override public void setAsText(String value) {
                try {
                    setValue(value == null || value.isBlank() ? null : LocalDate.parse(value));
                } catch (java.time.format.DateTimeParseException e) {
                    throw new IllegalArgumentException("Ngày phải có định dạng YYYY-MM-DD.", e);
                }
            }
        });
        binder.registerCustomEditor(LocalTime.class, new PropertyEditorSupport() {
            @Override public void setAsText(String value) {
                try {
                    setValue(value == null || value.isBlank() ? null : LocalTime.parse(value));
                } catch (java.time.format.DateTimeParseException e) {
                    throw new IllegalArgumentException("Giờ bắt đầu phải có định dạng HH:mm.", e);
                }
            }
        });
    }

    @GetMapping
    public String configuration(Model model, Authentication actor) {
        model.addAttribute("hardRules", constraints.getHardConstraints());
        model.addAttribute("sectionPolicy", sectionPolicy);
        var allWeights = constraints.getSoftWeightsMap();
        var canonicalWeights = new TreeMap<String, Integer>();
        for (String code : SC_CODES) canonicalWeights.put(code, allWeights.get(code));
        model.addAttribute("softWeights", canonicalWeights);
        model.addAttribute("officer", ScheduleWorkbenchController.hasRole(actor, "EXAM_OFFICER"));
        return "mvc/schedule/constraints";
    }

    @PostMapping("/soft")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String saveSoft(@RequestParam MultiValueMap<String, String> inputs, RedirectAttributes redirect) {
        var weights = new TreeMap<String, Integer>();
        for (String code : SC_CODES) {
            List<String> values = inputs.get(code);
            if (values == null || values.size() != 1) {
                throw new BusinessException("Mỗi ràng buộc mềm phải có đúng một trọng số.");
            }
            try {
                weights.put(code, Integer.parseInt(values.getFirst()));
            } catch (NumberFormatException invalid) {
                throw new BusinessException("Trọng số không hợp lệ cho " + code + ".");
            }
        }
        constraints.saveSoftWeights(weights);
        redirect.addFlashAttribute("notice", "Đã lưu trọng số ràng buộc mềm.");
        return "redirect:/mvc/constraints";
    }

    @GetMapping("/timeframe")
    public String timeframe(Model model, Authentication actor) {
        var capacity = timeframe.getCurrentTimeframe();
        var current = capacity != null && capacity.getConfig() != null ? capacity.getConfig() : initialTimeframe();
        model.addAttribute("capacity", capacity);
        model.addAttribute("timeframe", current);
        model.addAttribute("excluded", current.getExcludedDates() == null ? ""
                : String.join("\n", current.getExcludedDates().stream().map(LocalDate::toString).toList()));
        model.addAttribute("officer", ScheduleWorkbenchController.hasRole(actor, "EXAM_OFFICER"));
        return "mvc/schedule/timeframe";
    }

    @PostMapping("/timeframe")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String saveTimeframe(@Valid @ModelAttribute("timeframe") ExamTimeframeConfigDTO request,
            BindingResult errors, @RequestParam(defaultValue = "") String excluded, Model model,
            HttpServletResponse response, RedirectAttributes redirect) {
        if (!errors.hasErrors()) {
            try {
                request.setExcludedDates(excluded.lines().map(String::strip).filter(s -> !s.isEmpty())
                        .map(LocalDate::parse).toList());
            } catch (java.time.format.DateTimeParseException invalid) {
                errors.reject("excludedDates.invalid", "Ngày nghỉ phải theo định dạng YYYY-MM-DD, mỗi ngày một dòng.");
            }
        }
        if (!errors.hasErrors()) {
            try {
                timeframe.saveTimeframe(request);
                redirect.addFlashAttribute("notice", "Đã lưu khung thời gian thi.");
                return "redirect:/mvc/constraints/timeframe";
            } catch (BusinessException refused) {
                response.setStatus(refused.getCode());
                errors.reject("timeframe.invalid", refused.getMessage());
            }
        } else response.setStatus(400);
        model.addAttribute("excluded", excluded);
        model.addAttribute("officer", true);
        return "mvc/schedule/timeframe";
    }

    /** UI defaults from the original timeframe editor, with dates entered by the officer. */
    static ExamTimeframeConfigDTO initialTimeframe() {
        return ExamTimeframeConfigDTO.builder().requiredSlots(40).slots(List.of(
                defaultSlot(1, "Ca 1 (Sáng sớm)", LocalTime.of(7, 30)),
                defaultSlot(2, "Ca 2 (Cuối sáng)", LocalTime.of(9, 30)),
                defaultSlot(3, "Ca 3 (Đầu chiều)", LocalTime.of(13, 30)),
                defaultSlot(4, "Ca 4 (Cuối chiều)", LocalTime.of(15, 30))
        )).build();
    }

    private static ExamSlotConfigDTO defaultSlot(int number, String label, LocalTime start) {
        return ExamSlotConfigDTO.builder().slotNumber(number).label(label).startTime(start)
                .durationMinutes(90).bufferMinutes(20).enabled(true).build();
    }

    @GetMapping("/clusters")
    public String clusters(Model model, Authentication actor) {
        model.addAttribute("clusters", clustering.getSubjectClusters());
        model.addAttribute("officer", ScheduleWorkbenchController.hasRole(actor, "EXAM_OFFICER"));
        return "mvc/schedule/clusters";
    }

    @PostMapping("/clusters/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String saveCluster(@PathVariable Long id, @RequestParam String cluster, @RequestParam int targetWeek,
                              RedirectAttributes redirect) {
        clustering.updateSubjectClusters(List.of(SubjectClusterItemDTO.builder().id(id)
                .cluster(cluster).targetWeek(targetWeek).build()));
        redirect.addFlashAttribute("notice", "Đã cập nhật cụm và tuần dự kiến của môn thi.");
        return "redirect:/mvc/constraints/clusters";
    }
}
