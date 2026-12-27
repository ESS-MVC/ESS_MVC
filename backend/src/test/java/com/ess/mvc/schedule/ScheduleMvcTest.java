package com.ess.mvc.schedule;

import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleEditPolicy;
import com.ess.modules.solver.optimizer.SubjectClusteringService;
import com.ess.modules.solver.validator.Conflict;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScheduleMvcTest {
    @Test
    void freshDatabaseCanRenderTimeframeBeforeFirstSave() {
        ExamTimeframeService timeframe = mock(ExamTimeframeService.class);
        var controller = new ScheduleConstraintMvcController(mock(ConstraintConfigService.class), timeframe,
                mock(SubjectClusteringService.class));
        var model = new ExtendedModelMap();
        assertEquals("mvc/schedule/timeframe", controller.timeframe(model, null));
        var form = (ExamTimeframeConfigDTO) model.get("timeframe");
        assertNull(form.getStartDate());
        assertEquals(List.of(1,2,3,4), form.getSlots().stream().map(slot -> slot.getSlotNumber()).toList());
        verify(timeframe, never()).saveTimeframe(any());
    }

    @Test
    void conflictDoesNotReturnSuccessAndUsesFullPrecisionIdentifiers() throws Exception {
        var service = mock(ExamScheduleService.class);
        when(service.moveSession(any())).thenReturn(DragDropResultDTO.builder().moved(false).message("Phòng bận")
                .conflicts(List.of(Conflict.builder().conflictType("ROOM_CONFLICT").description("Trùng phòng").build()))
                .build());
        var read = mock(ScheduleMatrixReadService.class);
        when(read.belongsTo(6L, 9007199254740993L)).thenReturn(true);
        var mockMvc = MockMvcBuilders.standaloneSetup(new ScheduleMatrixController(service, new ScheduleEditPolicy(), read)).build();
        mockMvc.perform(post("/mvc/schedules/6/move-data").param("sessionId","9007199254740993")
                .param("targetRoomId","9007199254740997").param("targetDate","2027-01-06").param("targetTimeSlot","2"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.moved").value(false))
                .andExpect(jsonPath("$.conflicts[0].conflictType").value("ROOM_CONFLICT"));
        ArgumentCaptor<DragDropDTO> captured = ArgumentCaptor.forClass(DragDropDTO.class);
        verify(service).moveSession(captured.capture());
        assertEquals(9007199254740993L, captured.getValue().getSessionId());
        assertEquals(9007199254740997L, captured.getValue().getTargetRoomId());
        assertEquals(LocalDate.of(2027,1,6), captured.getValue().getTargetDate());
    }

    @Test
    void malformedMoveDateIsRejectedBeforeCallingScheduleService() throws Exception {
        var service = mock(ExamScheduleService.class);
        var mockMvc = MockMvcBuilders.standaloneSetup(new ScheduleMatrixController(service, new ScheduleEditPolicy(), mock(ScheduleMatrixReadService.class))).build();
        mockMvc.perform(post("/mvc/schedules/6/move-data").param("sessionId","1")
                .param("targetRoomId","7").param("targetDate","2027-99-99").param("targetTimeSlot","2"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.moved").value(false));
        verifyNoInteractions(service);
    }

    @Test
    void attendanceWithPotentialSbdWritesDoesNotAllowGet() throws Exception {
        var seating = mock(com.ess.modules.schedule.service.SeatingRollCallService.class);
        var controller = new ScheduleSeatingMvcController(mock(ExamScheduleService.class), new ScheduleEditPolicy(),
                seating, mock(com.ess.modules.schedule.service.ScheduleExportService.class));
        var mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/mvc/schedules/sessions/3/attendance")).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/mvc/schedules/5/rooms/2/attendance")).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(seating);
    }

    @Test
    void focusTranslationKeepsExactRoomAndRejectsExternalOrMalformedLinks() {
        var translate = new ScheduleWorkbenchController.FocusLinks();
        var focus = translate.decode("/dashboard/schedule-matrix?scheduleId=6&focusDate=2027-01-06&focusSlot=2&focusRoomId=19");
        assertNotNull(focus);
        assertEquals(6L, focus.scheduleId());
        assertEquals(LocalDate.of(2027,1,6), focus.date());
        assertEquals(2, focus.slot());
        assertEquals(19L, focus.roomId());
        assertNull(translate.decode("https://external.example/dashboard/schedule-matrix?scheduleId=6&focusDate=2027-01-06&focusSlot=2"));
        assertNull(translate.decode("/dashboard/schedule-matrix?scheduleId=6&focusDate=2027-01-06&focusSlot=9"));
    }
}
