package com.ess.modules.schedule.controller;

import com.ess.modules.constraint.service.*;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.dto.*;
import com.ess.modules.schedule.service.*;
import com.ess.modules.solver.optimizer.*;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.student.service.SubjectService;
import com.ess.mvc.schedule.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamScheduleControllerTest {
    private final ExamScheduleService schedules=mock(ExamScheduleService.class);
    private final ScheduleComparisonService comparison=mock(ScheduleComparisonService.class);
    private final CurrentSoftPenaltyReportService scores=mock(CurrentSoftPenaltyReportService.class);
    private final BottleneckAnalysisService bottlenecks=mock(BottleneckAnalysisService.class);
    private final SeatingRollCallService seating=mock(SeatingRollCallService.class);
    private final ScheduleMatrixReadService reads=mock(ScheduleMatrixReadService.class);
    private final ScheduleMatrixController matrixController=new ScheduleMatrixController(schedules,new ScheduleEditPolicy(),reads);
    private final ScheduleWorkbenchController workbench=new ScheduleWorkbenchController(schedules,mock(SolverJobCommands.class),
            mock(SolverJobStatusLookup.class),mock(SolverProgressService.class),bottlenecks,comparison,scores,
            mock(ExamTimeframeService.class),mock(SubjectService.class),mock(RoomService.class),mock(FacultyService.class));
    @Test void getScheduleMatrix_rendersSameData() {
        var matrix=ScheduleMatrixDTO.builder().scheduleId(10L).academicTerm("HK1 2026-2027").status("DRAFT")
                .locked(false).slots(List.of()).rooms(List.of()).sessions(List.of()).build();
        when(schedules.getScheduleMatrix(10L)).thenReturn(matrix);
        var model=new ExtendedModelMap();
        assertEquals("mvc/schedule/matrix",matrixController.matrix(10L,null,null,null,null,null,null,null,model));
        assertSame(matrix,model.get("matrix"));
        assertEquals(10L,((ScheduleMatrixDTO)model.get("matrix")).getScheduleId());
    }
    @Test void dragDropSession_returnsHttp409WhenConflictsDetected() {
        var req=DragDropDTO.builder().sessionId(501L).targetRoomId(2L).targetDate(LocalDate.of(2026,12,17)).targetTimeSlot(2).build();
        var conflict=Conflict.builder().conflictType("STUDENT_OVERLAP").sessionId1(501L)
                .description("Có 14 sinh viên bị trùng ca thi").isHardConstraint(true).build();
        when(reads.belongsTo(10L,501L)).thenReturn(true);
        when(schedules.moveSession(req)).thenReturn(DragDropResultDTO.builder().moved(false).message("Thao tác di chuyển phát sinh xung đột lịch thi.").conflicts(List.of(conflict)).build());
        var response=matrixController.moveData(10L,req,new BeanPropertyBindingResult(req,"drag"));
        assertEquals(409,response.getStatusCode().value()); assertNotNull(response.getBody()); assertFalse(response.getBody().moved());
        assertEquals("STUDENT_OVERLAP",response.getBody().conflicts().getFirst().conflictType());
    }
    @Test void compareSchedules_delegatesListOfIds() {
        var dto=ScheduleComparisonDTO.builder().recommendedScheduleId(2L).items(List.of(
                ScheduleMetricItemDTO.builder().scheduleId(1L).build(),ScheduleMetricItemDTO.builder().scheduleId(2L).build(),ScheduleMetricItemDTO.builder().scheduleId(3L).build())).build();
        when(comparison.compareSchedules(List.of(1L,2L,3L))).thenReturn(dto);
        var model=new ExtendedModelMap();var response=new MockHttpServletResponse();
        assertEquals("mvc/schedule/compare",workbench.compare(List.of(1L,2L,3L),null,model,response));
        assertEquals(200,response.getStatus()); assertEquals(2L,((ScheduleComparisonDTO)model.get("comparison")).getRecommendedScheduleId());
        verify(scores).report(List.of(1L,2L,3L));
    }
    @Test void previewRoomSeating_returnsSavedSeatingForLockedSchedule() {
        var candidate=SeatingCandidateDTO.builder().seatNumber(1).sbd("A101-001").mssv("123456").fullName("Nguyễn Văn A").classGroup("CNTT-K62").build();
        when(seating.previewSeatingForScheduleRoom(10L,20L,null)).thenReturn(List.of(candidate));
        when(schedules.getScheduleMatrix(10L)).thenReturn(ScheduleMatrixDTO.builder().status("PUBLISHED").locked(true).build());
        var controller=new ScheduleSeatingMvcController(schedules,new ScheduleEditPolicy(),seating,mock(ScheduleExportService.class));var model=new ExtendedModelMap();
        assertEquals("mvc/schedule/seating",controller.roomSeating(10L,20L,null,null,model));
        assertEquals(List.of(candidate),model.get("roster"));assertEquals("A101-001",candidate.getSbd());assertEquals(1,candidate.getSeatNumber());
        assertEquals(false,model.get("canSeat"));verify(seating,never()).generateSeatingForScheduleRoom(anyLong(),anyLong(),nullable(Long.class));
    }
    @Test void selectOfficialSchedule_redirectsToExactSchedule() {
        var dto=SelectOfficialResultDTO.builder().officialScheduleId(2L).archivedScheduleIds(List.of(1L)).build();
        when(comparison.selectOfficialSchedule(2L)).thenReturn(dto);
        var redirect=new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/schedules/{scheduleId}/matrix",workbench.select(2L,redirect));
        assertEquals("2",redirect.getAttribute("scheduleId"));verify(comparison).selectOfficialSchedule(2L);
    }
    @Test void detectBottlenecks_rendersStructuredBottleneckItems() {
        var req=ScheduleRequestDTO.builder().academicTerm("HK1_2026_2027").startDate(LocalDate.of(2026,12,14)).endDate(LocalDate.of(2026,12,19)).build();
        var item=BottleneckItemDTO.builder().severity("ERROR").subjectCode("IT3011").deficitCount(120).missingRooms(3).recommendation("Bổ sung 3 phòng máy tính").build();
        when(bottlenecks.analyzeBottlenecks(req)).thenReturn(List.of(item));
        var model=new ExtendedModelMap();var response=new MockHttpServletResponse();
        assertEquals("mvc/schedule/generate",workbench.preflight(req,new BeanPropertyBindingResult(req,"scheduleRequest"),model,response));
        assertEquals(200,response.getStatus());assertEquals(List.of(item),model.get("warnings"));
        assertEquals("IT3011",item.getSubjectCode());verify(bottlenecks).analyzeBottlenecks(req);
    }
}
