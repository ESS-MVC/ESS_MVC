package com.ess.mvc.schedule;

import com.ess.modules.constraint.service.CurrentSoftPenaltyReportService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.dto.ScheduleComparisonDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO.DisplayMetric;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleComparisonService;
import com.ess.modules.schedule.service.SolverProgressService;
import com.ess.modules.solver.optimizer.BottleneckAnalysisService;
import com.ess.modules.solver.optimizer.SolverJobCommands;
import com.ess.modules.solver.optimizer.SolverJobStatusLookup;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.ess.modules.student.service.SubjectService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleWorkbenchExperienceTest {
    private final ExamScheduleService schedules=mock(ExamScheduleService.class);
    private final ScheduleComparisonService compare=mock(ScheduleComparisonService.class);
    private final CurrentSoftPenaltyReportService soft=mock(CurrentSoftPenaltyReportService.class);
    private final ScheduleWorkbenchController controller=new ScheduleWorkbenchController(schedules,mock(SolverJobCommands.class),
        mock(SolverJobStatusLookup.class),mock(SolverProgressService.class),mock(BottleneckAnalysisService.class),compare,soft,
        mock(ExamTimeframeService.class),mock(SubjectService.class),mock(RoomService.class),mock(FacultyService.class));

    @Test void emptyPickerReturnsUsablePageWithoutCallingComparison() {
        var m=new ExtendedModelMap(); var response=new MockHttpServletResponse();
        assertEquals("mvc/schedule/compare",controller.compare(null,null,m,response));
        assertEquals(200,response.getStatus()); assertEquals(List.of(),m.get("selectedIds"));
        verifyNoInteractions(compare,soft);
    }
    @Test void invalidPickerRetainsSelectionsWithoutQueryingComparison() {
        var m=new ExtendedModelMap(); var response=new MockHttpServletResponse();
        assertEquals("mvc/schedule/compare",controller.compare(List.of(1L,1L),null,m,response));
        assertEquals(400,response.getStatus()); assertEquals(List.of(1L),m.get("selectedIds"));
        verifyNoInteractions(compare,soft);
    }
    @Test void comparePreservesExactIdsAndUsesSameMetricIdsForSoftDetail() {
        var ids=List.of(9007199254740993L,9007199254740997L);
        var result=ScheduleComparisonDTO.builder().items(ids.stream().map(id->ScheduleMetricItemDTO.builder().scheduleId(id).build()).toList()).build();
        when(compare.compareSchedules(ids)).thenReturn(result);
        var m=new ExtendedModelMap(); var response=new MockHttpServletResponse();
        assertEquals("mvc/schedule/compare",controller.compare(ids,null,m,response));
        assertSame(result,m.get("comparison")); assertEquals(ids,m.get("selectedIds"));
        verify(soft).report(ids);
    }
    @Test void everyRequiredMetricHighlightsMeasuredBestAndTiesNotMissingPlaceholders() {
        var first = ScheduleMetricItemDTO.builder().scheduleId(1L).fitnessScore(90).softViolationCount(3)
                .studentConsecutiveExams(1).invigilatorLoadDeviation(0).averageRoomUtilization(82).totalExamDays(2).build();
        var second = ScheduleMetricItemDTO.builder().scheduleId(2L).fitnessScore(80).softViolationCount(1)
                .studentConsecutiveExams(1).invigilatorLoadDeviation(0.5).averageRoomUtilization(91).totalExamDays(3).build();
        var missing = ScheduleMetricItemDTO.builder().scheduleId(3L).fitnessScore(Double.NaN)
                .unavailableDisplayMetrics(Set.of(DisplayMetric.SOFT_VIOLATIONS, DisplayMetric.CONSECUTIVE_EXAMS,
                        DisplayMetric.INVIGILATOR_DEVIATION, DisplayMetric.ROOM_UTILIZATION, DisplayMetric.EXAM_DAYS))
                .build();

        var rows = ScheduleWorkbenchController.comparisonHighlights(List.of(first, second, missing));
        var one = rows.get(1L);
        var two = rows.get(2L);
        assertEquals(6, one.size());
        assertTrue(one.get("fitness").best());
        assertTrue(two.get("soft-violations").best());
        assertTrue(one.get("consecutive-exams").best());
        assertTrue(two.get("consecutive-exams").best());
        assertTrue(one.get("consecutive-exams").tie());
        assertTrue(two.get("consecutive-exams").tie());
        assertTrue(one.get("invigilator-deviation").best());
        assertEquals("0.0", one.get("invigilator-deviation").label());
        assertFalse(two.get("invigilator-deviation").best());
        assertTrue(two.get("room-utilization").best());
        assertTrue(one.get("exam-days").best());
        assertTrue(rows.get(3L).values().stream().allMatch(cell -> !cell.best() && "—".equals(cell.label())));
    }

    @Test void realComparisonMetricCellsRenderWithTheActualControllerModel() throws Exception {
        var a = ScheduleMetricItemDTO.builder().scheduleId(10L).fitnessScore(90).studentConsecutiveExams(1)
                .invigilatorLoadDeviation(0).totalExamDays(2).totalSessions(5).build();
        var b = ScheduleMetricItemDTO.builder().scheduleId(20L).fitnessScore(80).studentConsecutiveExams(1)
                .invigilatorLoadDeviation(0.5).totalExamDays(3).totalSessions(5).build();
        var c = ScheduleMetricItemDTO.builder().scheduleId(30L)
                .unavailableDisplayMetrics(Set.of(DisplayMetric.CONSECUTIVE_EXAMS, DisplayMetric.INVIGILATOR_DEVIATION))
                .build();
        var ids = List.of(10L, 20L, 30L);
        when(compare.compareSchedules(ids)).thenReturn(ScheduleComparisonDTO.builder()
                .items(List.of(a,b,c)).recommendedScheduleId(10L).build());
        var m = new ExtendedModelMap();
        assertEquals("mvc/schedule/compare", controller.compare(ids,null,m,new MockHttpServletResponse()));

        // Render the unmodified production metric cell using the actual Spring/Thymeleaf engine.
        // This catches parser/conversion errors that assertions on the Java view model cannot detect.
        String source;
        try (var template = getClass().getResourceAsStream("/templates/mvc/schedule/compare.html")) {
            assertNotNull(template);
            source = new String(template.readAllBytes(), StandardCharsets.UTF_8);
        }
        int start = source.indexOf("<td th:each=\"key : ");
        assertTrue(start>=0,"production metric cell must exist");
        int end = source.indexOf("</td>", start);
        assertTrue(end>start);
        var resolver = new StringTemplateResolver();
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCacheable(false);
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context = new Context(Locale.forLanguageTag("vi"));
        context.setVariables(m);
        var highlights = (Map<?, ?>) m.get("comparisonHighlights");
        context.setVariable("s", a);
        context.setVariable("metrics", highlights.get(10L));
        String first = engine.process(source.substring(start,end+5),context);
        assertEquals(6,first.split("<td ",-1).length-1);
        assertTrue(first.contains("data-metric=\"consecutive-exams\""));
        assertTrue(first.contains("data-metric=\"invigilator-deviation\""));
        assertTrue(first.contains("metric-best"));
        assertTrue(first.contains("Đồng hạng tốt nhất"));
        context.setVariable("s", c);
        context.setVariable("metrics", highlights.get(30L));
        String missing = engine.process(source.substring(start,end+5),context);
        assertEquals(6,missing.split("<td ",-1).length-1);
        assertTrue(missing.contains("data-metric=\"consecutive-exams\""));
        assertTrue(missing.contains("—"));
        assertFalse(missing.contains("data-metric=\"invigilator-deviation\" class=\"metric-best\""));
    }

    @Test void directCompareLinkUsesPositiveDistinctIdsOnlyForCompletedJob() {
        var result=AlgorithmResultDTO.builder().status("COMPLETED").scheduleIds(Arrays.asList(1L,1L,null,-1L,2L,3L,4L)).build();
        assertEquals(List.of(1L,2L,3L),ScheduleWorkbenchController.comparisonIds(result));
        result.setStatus("FAILED");
        assertTrue(ScheduleWorkbenchController.comparisonIds(result).isEmpty());
    }
}
