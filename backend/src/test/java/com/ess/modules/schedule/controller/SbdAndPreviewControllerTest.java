package com.ess.modules.schedule.controller;

import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.dto.ScheduleMatrixDTO;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

class SbdAndPreviewControllerTest extends NativeSeatingMvcTestSupport {
    @Test void autoSortSbd_AsExamOfficer_ReturnsGeneratedCandidates() throws Exception {
        var candidates = List.of(SeatingCandidateDTO.builder().seatNumber(1).sbd("HK126_A201_001").mssv("4651050001")
                .fullName("Lê Thị An").classGroup("CNTT46A").build());
        when(seatingRollCallService.autoSortAndGenerateSbd(100L)).thenReturn(candidates);
        when(seatingRollCallService.previewSessionStudents(100L)).thenReturn(candidates);
        var officer=actor("EXAM_OFFICER");
        mockMvc.perform(post("/mvc/schedules/sessions/100/auto-sort").session(officer).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/mvc/schedules/sessions/100/students"));
        mockMvc.perform(get("/mvc/schedules/sessions/100/students").session(officer))
                .andExpect(status().isOk()).andExpect(view().name("mvc/schedule/seating"))
                .andExpect(model().attribute("roster", candidates));
        verify(seatingRollCallService).autoSortAndGenerateSbd(100L);
        verify(seatingRollCallService).previewSessionStudents(100L);
    }
    @Test void previewSessionStudents_AsAdmin_ReturnsCandidates() throws Exception {
        var candidates=List.of(SeatingCandidateDTO.builder().seatNumber(1).sbd("HK126_A201_001").mssv("4651050001").fullName("Lê Thị An").build(),
                SeatingCandidateDTO.builder().seatNumber(2).sbd("HK126_A201_002").mssv("4651050002").fullName("Trần Minh Bình").build());
        when(seatingRollCallService.previewSessionStudents(100L)).thenReturn(candidates);
        mockMvc.perform(get("/mvc/schedules/sessions/100/students").session(actor("ADMIN")))
                .andExpect(status().isOk()).andExpect(model().attribute("roster", candidates))
                .andExpect(model().attribute("canSeat", false));
        verify(seatingRollCallService).previewSessionStudents(100L);
    }
    @Test void sbdGenerateEndpoints_AsAdmin_Returns403WhilePreviewAllowed() throws Exception {
        var admin=actor("ADMIN");
        mockMvc.perform(post("/mvc/schedules/10/rooms/5/seating").session(admin).with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(post("/mvc/schedules/sessions/100/auto-sort").session(admin).with(csrf())).andExpect(status().isForbidden());
        when(examScheduleService.getScheduleMatrix(10L)).thenReturn(ScheduleMatrixDTO.builder().locked(true).status("PUBLISHED").build());
        when(seatingRollCallService.previewSeatingForScheduleRoom(10L,5L,null)).thenReturn(List.of());
        mockMvc.perform(get("/mvc/schedules/10/rooms/5/seating").session(admin))
                .andExpect(status().isOk()).andExpect(model().attribute("canSeat", false));
        verify(seatingRollCallService,never()).autoSortAndGenerateSbd(anyLong());
        verify(seatingRollCallService,never()).generateSeatingForScheduleRoom(anyLong(),anyLong(),nullable(Long.class));
    }
    @Test void sbdEndpoints_AsStudent_Returns403() throws Exception {
        var student=actor("STUDENT");
        mockMvc.perform(post("/mvc/schedules/sessions/100/auto-sort").session(student).with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(get("/mvc/schedules/sessions/100/students").session(student)).andExpect(status().isForbidden());
        verifyNoInteractions(seatingRollCallService);
    }
    @Test void missingCsrfNeverMutatesSbd() throws Exception {
        mockMvc.perform(post("/mvc/schedules/sessions/100/auto-sort").session(actor("EXAM_OFFICER"))).andExpect(status().isForbidden());
        verifyNoInteractions(seatingRollCallService);
    }
}
