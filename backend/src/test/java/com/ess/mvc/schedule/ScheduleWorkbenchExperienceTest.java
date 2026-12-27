package com.ess.mvc.schedule;

import com.ess.modules.constraint.service.CurrentSoftPenaltyReportService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.dto.ScheduleComparisonDTO;
import com.ess.modules.schedule.dto.ScheduleMetricItemDTO;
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
import java.util.Arrays;
import java.util.List;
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
    @Test void directCompareLinkUsesPositiveDistinctIdsOnlyForCompletedJob() {
        var result=AlgorithmResultDTO.builder().status("COMPLETED").scheduleIds(Arrays.asList(1L,1L,null,-1L,2L,3L,4L)).build();
        assertEquals(List.of(1L,2L,3L),ScheduleWorkbenchController.comparisonIds(result));
        result.setStatus("FAILED");
        assertTrue(ScheduleWorkbenchController.comparisonIds(result).isEmpty());
    }
}
