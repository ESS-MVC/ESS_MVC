package com.ess.modules.report.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.report.dto.ReportOverviewDTO;
import com.ess.modules.report.service.ReportExportService;
import com.ess.modules.report.service.ReportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportControllerTest {

    @Mock
    private ReportService reportService;
    @Mock
    private ReportExportService reportExportService;

    @InjectMocks
    private ReportController controller;

    @Test
    void classIsProtectedForAdminAndExamOfficer() {
        PreAuthorize annotation = ReportController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(annotation);
        assertTrue(annotation.value().contains("ADMIN"));
        assertTrue(annotation.value().contains("EXAM_OFFICER"));
    }

    @Test
    void getOverview_returnsApiResponseEnvelope() {
        ReportOverviewDTO dto = ReportOverviewDTO.builder().scheduleId(10L).totalSessions(5).build();
        when(reportService.getOverview(10L, null, null, null)).thenReturn(dto);

        ResponseEntity<ApiResponse<ReportOverviewDTO>> res = controller.getOverview(10L, null, null, null);

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertNotNull(res.getBody());
        assertTrue(res.getBody().isSuccess());
        assertEquals(5, res.getBody().getData().getTotalSessions());
    }

    @Test
    void exportReport_returnsAttachmentBytes() {
        byte[] payload = new byte[]{'P', 'K', 3, 4};
        when(reportExportService.exportToExcel(10L, null, null, null)).thenReturn(payload);

        ResponseEntity<byte[]> res = controller.exportReport("xlsx", 10L, null, null, null);

        assertEquals(HttpStatus.OK, res.getStatusCode());
        assertArrayEquals(payload, res.getBody());
        assertNotNull(res.getHeaders().getContentDisposition().getFilename());
        assertTrue(res.getHeaders().getContentDisposition().getFilename().endsWith(".xlsx"));
    }
}
