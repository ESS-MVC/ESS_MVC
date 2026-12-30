package com.ess.mvc.schedule;

import com.ess.common.exception.BusinessException;
import com.ess.common.enums.RoomType;
import com.ess.modules.constraint.service.CurrentSoftPenaltyReportService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO.DisplayMetric;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleComparisonService;
import com.ess.modules.schedule.service.SolverProgressService;
import com.ess.modules.solver.optimizer.BottleneckAnalysisService;
import com.ess.modules.solver.optimizer.SolverJobCommands;
import com.ess.modules.solver.optimizer.SolverJobStatusLookup;
import com.ess.modules.student.service.SubjectService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import java.util.regex.Pattern;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

@Controller
@RequestMapping("/mvc/schedules")
@PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
@RequiredArgsConstructor
public class ScheduleWorkbenchController {
    private final ExamScheduleService schedules;
    private final SolverJobCommands jobs;
    private final SolverJobStatusLookup statuses;
    private final SolverProgressService progress;
    private final BottleneckAnalysisService bottlenecks;
    private final ScheduleComparisonService comparison;
    private final CurrentSoftPenaltyReportService softReports;
    private final ExamTimeframeService timeframe;
    private final SubjectService subjects;
    private final RoomService rooms;
    private final com.ess.modules.lecturer.service.FacultyService facultyService;
    @org.springframework.beans.factory.annotation.Autowired private ScheduleSnapshotPresentation snapshotPresentation;
    @org.springframework.beans.factory.annotation.Value("${app.section-policy.mutation-ready:false}") private boolean sectionMutationReady;
    @org.springframework.beans.factory.annotation.Value("${app.section-policy.enabled:false}") private boolean sectionPolicy;

    @ModelAttribute("scheduleFocus")
    public FocusLinks focusLinks() { return new FocusLinks(); }

    public static final class FocusLinks {
        private static final Pattern LEGACY = Pattern.compile(
                "^/dashboard/schedule-matrix[?]scheduleId=([0-9]+)&focusDate=([0-9]{4}-[0-9]{2}-[0-9]{2})&focusSlot=([1-4])(?:&focusRoomId=([0-9]+))?$");

        public Focus decode(String targetRoute) {
            if (targetRoute == null || targetRoute.length() > 180) return null;
            var match = LEGACY.matcher(targetRoute);
            if (!match.matches()) return null;
            try {
                Long room = match.group(4) == null ? null : Long.valueOf(match.group(4));
                long schedule = Long.parseLong(match.group(1));
                if (schedule <= 0 || (room != null && room <= 0)) return null;
                return new Focus(schedule, LocalDate.parse(match.group(2)), Integer.parseInt(match.group(3)), room);
            } catch (NumberFormatException | java.time.format.DateTimeParseException e) {
                return null;
            }
        }
    }

    public record Focus(long scheduleId, LocalDate date, int slot, Long roomId) {}

    @InitBinder("scheduleRequest")
    void bindSchedule(WebDataBinder binder) {
        binder.setAllowedFields("academicTerm", "startDate", "endDate", "subjectIds", "availableRoomIds", "organizingFacultyId",
                "populationSize", "maxGenerations", "solutionCount", "mcqProctors");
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

    @GetMapping
    public String list(Model model, Authentication auth) {
        var list = schedules.listSchedules();
        model.addAttribute("schedules", list);
        model.addAttribute("scopeBySchedule", snapshotPresentation == null ? java.util.Map.of()
                : snapshotPresentation.scheduleScopes(list.stream().map(s -> s.getId()).toList()));
        model.addAttribute("officer", hasRole(auth, "EXAM_OFFICER"));
        return "mvc/schedule/list";
    }

    @GetMapping("/generate")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String generateForm(Model model) {
        var capacity = timeframe.getCurrentTimeframe();
        var configured = capacity == null ? null : capacity.getConfig();
        model.addAttribute("scheduleRequest", ScheduleRequestDTO.builder()
                .mcqProctors(ExamStaffingPolicy.DEFAULT_MCQ_PROCTORS)
                                .startDate(configured != null ? configured.getStartDate() : null)
                .endDate(configured != null ? configured.getEndDate() : null).build());
        return withOptions(model);
    }

    @PostMapping("/preflight")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String preflight(@Valid @ModelAttribute("scheduleRequest") ScheduleRequestDTO request, BindingResult errors,
                            Model model, HttpServletResponse response) {
        if (errors.hasErrors()) response.setStatus(400);
        else {
            try {
                request.setMcqProctors(ExamStaffingPolicy.normalizeMcqProctors(request.getMcqProctors()));
                model.addAttribute("warnings", bottlenecks.analyzeBottlenecks(request));
            } catch (BusinessException ex) {
                response.setStatus(ex.getCode());
                model.addAttribute("error", ex.getMessage());
            }
        }
        return withOptions(model);
    }

    @PostMapping("/generate")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String generate(@Valid @ModelAttribute("scheduleRequest") ScheduleRequestDTO request, BindingResult errors,
                            Model model, HttpServletResponse response, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            response.setStatus(400);
            return withOptions(model);
        }
        try {
            request.setMcqProctors(ExamStaffingPolicy.normalizeMcqProctors(request.getMcqProctors()));
            redirect.addAttribute("jobId", jobs.queueAutoScheduling(request));
            return "redirect:/mvc/schedules/jobs/{jobId}";
        } catch (BusinessException ex) {
            response.setStatus(ex.getCode());
            model.addAttribute("error", ex.getMessage());
            return withOptions(model);
        }
    }

    @GetMapping("/jobs/{jobId}")
    public String job(@PathVariable String jobId, Model model, HttpServletResponse response) {
        // Status is durable in the Solver; snapshots only supply display progress.
        response.setHeader("Cache-Control", "no-store");
        var result = statuses.getJobStatus(jobId);
        var snapshot = progress.getProgressSnapshot(jobId);
        model.addAttribute("result", result);
        model.addAttribute("comparisonIds", comparisonIds(result));
        model.addAttribute("progress", snapshot);
        model.addAttribute("pending", result.getStatus() != null
                && !Set.of("COMPLETED", "FAILED", "INFEASIBLE", "CANCELLED", "NOT_FOUND", "NOTFOUND")
                        .contains(result.getStatus()));
        return "mvc/schedule/job";
    }

    static List<Long> comparisonIds(com.ess.modules.solver.validator.AlgorithmResultDTO result) {
        if (!"COMPLETED".equals(result.getStatus()) || result.getScheduleIds() == null) return List.of();
        return result.getScheduleIds().stream().filter(id -> id != null && id > 0).distinct().limit(3).toList();
    }

    @GetMapping("/compare")
    public String compare(@RequestParam(required = false) List<Long> scheduleIds, Authentication actor,
                          Model model, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        List<Long> selected = scheduleIds == null ? List.of() : scheduleIds.stream().distinct().toList();
        model.addAttribute("options", schedules.listSchedules());
        model.addAttribute("selectedIds", selected);
        model.addAttribute("officer", hasRole(actor, "EXAM_OFFICER"));
        if (selected.isEmpty()) return "mvc/schedule/compare";
        if (selected.size() < 2 || selected.size() > 3 || selected.stream().anyMatch(id -> id == null || id <= 0)) {
            response.setStatus(400);
            model.addAttribute("error", "Vui lòng chọn từ 2 đến 3 phương án lịch thi khác nhau để so sánh.");
            return "mvc/schedule/compare";
        }
        try {
            var result = comparison.compareSchedules(selected);
            model.addAttribute("comparison", result);
            model.addAttribute("comparisonHighlights", comparisonHighlights(result.getItems()));
            model.addAttribute("comparisonMetricKeys", COMPARISON_COLUMNS.stream().map(ComparisonColumn::key).toList());
            model.addAttribute("soft", softReports.report(
                    result.getItems().stream().map(item -> item.getScheduleId()).toList()));
        } catch (BusinessException ex) {
            response.setStatus(ex.getCode());
            model.addAttribute("error", ex.getMessage());
        }
        return "mvc/schedule/compare";
    }

    public record MetricHighlight(String label, boolean best, boolean tie) {}

    private record ComparisonColumn(DisplayMetric metric, String key, Function<ScheduleMetricItemDTO, Number> value,
                                    boolean higherIsBetter, String suffix) {}
    private static final List<ComparisonColumn> COMPARISON_COLUMNS = List.of(
            new ComparisonColumn(DisplayMetric.FITNESS, "fitness", ScheduleMetricItemDTO::getFitnessScore, true, ""),
            new ComparisonColumn(DisplayMetric.SOFT_VIOLATIONS, "soft-violations",
                    ScheduleMetricItemDTO::getSoftViolationCount, false, ""),
            new ComparisonColumn(DisplayMetric.CONSECUTIVE_EXAMS, "consecutive-exams",
                    ScheduleMetricItemDTO::getStudentConsecutiveExams, false, ""),
            new ComparisonColumn(DisplayMetric.INVIGILATOR_DEVIATION, "invigilator-deviation",
                    ScheduleMetricItemDTO::getInvigilatorLoadDeviation, false, ""),
            new ComparisonColumn(DisplayMetric.ROOM_UTILIZATION, "room-utilization",
                    ScheduleMetricItemDTO::getAverageRoomUtilization, true, "%"),
            new ComparisonColumn(DisplayMetric.EXAM_DAYS, "exam-days",
                    ScheduleMetricItemDTO::getTotalExamDays, false, ""));

    /** Presentation-only per-metric winners, independent of selection and overall recommendation. */
    static Map<Long, Map<String, MetricHighlight>> comparisonHighlights(List<ScheduleMetricItemDTO> items) {
        var results = new LinkedHashMap<Long, Map<String, MetricHighlight>>();
        for (var item : items) results.put(item.getScheduleId(), new LinkedHashMap<>());
        for (var column : COMPARISON_COLUMNS) {
            var values = new HashMap<Long, Number>();
            double best = column.higherIsBetter() ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            int winnerCount = 0;
            for (var item : items) {
                var unavailable = item.getUnavailableDisplayMetrics();
                var value = column.value().apply(item);
                if (value == null || !Double.isFinite(value.doubleValue())
                        || (unavailable != null && unavailable.contains(column.metric()))) continue;
                values.put(item.getScheduleId(), value);
                if (value.doubleValue() == best) {
                    winnerCount++;
                } else if (column.higherIsBetter() ? value.doubleValue() > best : value.doubleValue() < best) {
                    best = value.doubleValue();
                    winnerCount = 1;
                }
            }
            for (var item : items) {
                var value = values.get(item.getScheduleId());
                boolean winner = value != null && value.doubleValue() == best;
                results.get(item.getScheduleId()).put(column.key(), new MetricHighlight(
                        value == null ? "—" : value + column.suffix(), winner, winner && winnerCount > 1));
            }
        }
        return results;
    }

    @PostMapping("/{scheduleId}/select")
    public String select(@PathVariable Long scheduleId, RedirectAttributes redirect) {
        var selected = comparison.selectOfficialSchedule(scheduleId);
        redirect.addFlashAttribute("notice", "Đã chọn phương án chính thức và lưu trữ các phương án còn lại.");
        redirect.addAttribute("scheduleId", selected.getOfficialScheduleId());
        return "redirect:/mvc/schedules/{scheduleId}/matrix";
    }

    @GetMapping("/{scheduleId}/bottlenecks")
    public String warnings(@PathVariable Long scheduleId, Model model) {
        schedules.getScheduleMatrix(scheduleId);
        model.addAttribute("scheduleId", scheduleId);
        model.addAttribute("warnings", bottlenecks.analyzeBottlenecksForSchedule(scheduleId));
        return "mvc/schedule/warnings";
    }

    private String withOptions(Model model) {
        model.addAttribute("subjects", subjects.getAllSubjects());
        model.addAttribute("sectionPolicy",sectionPolicy);
        model.addAttribute("sectionMutationReady",sectionMutationReady);
        model.addAttribute("faculties",facultyService.getFaculties());
        // Historic room types remain visible in catalog and saved schedules, not in new plans.
        model.addAttribute("rooms", rooms.getAllRooms().stream()
                .filter(room -> Boolean.TRUE.equals(room.getIsActive()))
                .filter(room -> room.getRoomType() == RoomType.STANDARD
                        || room.getRoomType() == RoomType.LAB
                        || room.getRoomType() == RoomType.COMPUTER_ROOM)
                .toList());
        return "mvc/schedule/generate";
    }

    static boolean hasRole(Authentication auth, String role) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }
}
