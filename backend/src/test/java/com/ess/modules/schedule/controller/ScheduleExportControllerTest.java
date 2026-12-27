package com.ess.modules.schedule.controller;

import com.ess.common.exception.BusinessException;
import com.ess.config.JwtAuthenticationFilter;
import com.ess.config.JwtTokenProvider;
import com.ess.config.SecurityConfig;
import com.ess.modules.schedule.service.ScheduleExportService;
import com.ess.modules.schedule.service.SeatingRollCallService;
import org.junit.jupiter.api.DisplayName;
import com.ess.modules.auth.service.AuthSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScheduleExportControllerTest extends NativeSeatingMvcTestSupport {
    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/rooms/{roomId}/attendance returns Excel with attachment header")
    void exportRoomAttendance_WhenXlsx_ReturnsExcelBinary() throws Exception {
        when(seatingRollCallService.exportRoomAttendanceExcel(10L, 1L)).thenReturn(new byte[]{'P', 'K', 3, 4});

        mockMvc.perform(post("/mvc/schedules/10/rooms/1/attendance").session(actor("EXAM_OFFICER")).with(csrf()).param("format", "xlsx"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        containsString("bang-diem-danh-phong-1.xlsx")));
    }

    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/rooms/{roomId}/attendance returns PDF with attachment header")
    void exportRoomAttendance_WhenPdf_ReturnsPdfBinary() throws Exception {
        when(seatingRollCallService.exportRoomAttendancePDF(10L, 1L)).thenReturn("%PDF-1.4".getBytes());

        mockMvc.perform(post("/mvc/schedules/10/rooms/1/attendance").session(actor("ADMIN")).with(csrf()).param("format", "pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string("Content-Disposition",
                        containsString("bang-diem-danh-phong-1.pdf")));
    }

    @Test

    @DisplayName("MVC /mvc/schedules/sessions/{sessionId}/attendance returns PDF binary")
    void exportSessionAttendance_WhenPdf_ReturnsPdfBinary() throws Exception {
        when(seatingRollCallService.exportRollCallPDF(100L)).thenReturn("%PDF-1.4".getBytes());

        mockMvc.perform(post("/mvc/schedules/sessions/100/attendance").session(actor("EXAM_OFFICER")).with(csrf()).param("format", "pdf"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string("Content-Disposition",
                        containsString("bang-diem-danh-ca-100.pdf")));
    }

    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/export passes all filters and returns Excel")
    void exportMasterSchedule_WhenXlsxWithFilters_ReturnsExcelBinary() throws Exception {
        when(scheduleExportService.exportMasterScheduleExcel(eq(10L), any())).thenReturn(new byte[]{'P', 'K', 3, 4});

        mockMvc.perform(get("/mvc/schedules/10/export").session(actor("EXAM_OFFICER"))
                        .param("format", "xlsx")
                        .param("faculty", "CNTT")
                        .param("examDate", "2026-12-16")
                        .param("timeSlot", "1")
                        .param("subject", "IT3011"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        containsString("lich-thi-tong-the-10.xlsx")));
    }

    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/export returns HTTP 400 when schedule is DRAFT")
    void exportMasterSchedule_WhenDraft_ReturnsHttp400() throws Exception {
        when(scheduleExportService.exportMasterSchedulePdf(eq(10L), any()))
                .thenThrow(new BusinessException(400, "Chỉ cho phép xuất lịch khi đã phê duyệt."));

        mockMvc.perform(get("/mvc/schedules/10/export").session(actor("ADMIN")).param("format", "pdf"))
                .andExpect(status().isBadRequest())
                
                .andExpect(view().name("mvc/schedule/error")).andExpect(model().attributeExists("error"));
    }

    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/export rejects unsupported format with HTTP 400")
    void exportMasterSchedule_WhenInvalidFormat_ReturnsHttp400() throws Exception {
        mockMvc.perform(get("/mvc/schedules/10/export").session(actor("EXAM_OFFICER")).param("format", "docx"))
                .andExpect(status().isBadRequest())
                ;
    }

    @Test

    @DisplayName("MVC /mvc/schedules/{scheduleId}/export denies STUDENT with HTTP 403")
    void exportMasterSchedule_WhenStudentRole_ReturnsHttp403() throws Exception {
        mockMvc.perform(get("/mvc/schedules/10/export").session(actor("STUDENT")).param("format", "xlsx"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("MVC /mvc/schedules/{scheduleId}/rooms/{roomId}/attendance redirects unauthenticated to login")
    void exportRoomAttendance_WhenUnauthenticated_ReturnsHttp401() throws Exception {
        mockMvc.perform(post("/mvc/schedules/10/rooms/1/attendance").with(csrf()).param("format", "pdf"))
                .andExpect(status().is3xxRedirection());
    }
}
