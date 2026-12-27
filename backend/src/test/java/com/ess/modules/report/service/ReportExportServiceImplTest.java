package com.ess.modules.report.service;

import com.ess.modules.report.dto.*;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportExportServiceImplTest {

    @Mock
    private ReportService reportService;

    @InjectMocks
    private ReportExportServiceImpl exportService;

    private ReportOverviewDTO sampleOverview() {
        return ReportOverviewDTO.builder()
                .scheduleId(10L)
                .academicTerm("HK1 2026-2027")
                .totalSessions(12)
                .totalStudentTurns(420)
                .usedRoomsCount(8)
                .totalActiveRoomsCount(10)
                .averageRoomUtilization(82.5)
                .activeInvigilatorsCount(16)
                .invigilatorLoadDeviation(0.65)
                .theorySessionsCount(9)
                .labSessionsCount(3)
                .buildingStats(List.of(
                        BuildingUtilizationDTO.builder().building("A").usedRooms(5).totalSessions(8).totalCapacity(320).averageUtilization(85.0).build()
                ))
                .dailySlotStats(List.of(
                        DailySlotStatDTO.builder().examDate(LocalDate.of(2026, 12, 16)).slot1Count(3).slot2Count(3).slot3Count(2).slot4Count(1).totalSessions(9).totalStudents(310).build()
                ))
                .invigilatorWorkload(List.of(
                        InvigilatorWorkloadDTO.builder().invigilatorId(1L).teacherCode("GV01").fullName("Nguyễn Văn A").assignedSessions(6).maxDutySlots(8).loadPercentage(75.0).workloadStatus("BALANCED").build()
                ))
                .topSubjects(List.of())
                .build();
    }

    @Test
    void exportToExcel_buildsFourNamedSheets() throws Exception {
        when(reportService.getOverview(any(), any(), any(), any())).thenReturn(sampleOverview());

        byte[] bytes = exportService.exportToExcel(10L, null, null, null);

        assertTrue(bytes.length > 100);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals(4, wb.getNumberOfSheets());
            assertEquals("TongQuan", wb.getSheetName(0));
            assertEquals("ToaNha", wb.getSheetName(1));
            assertEquals("CaTheoNgay", wb.getSheetName(2));
            assertEquals("TaiGiangVien", wb.getSheetName(3));
        }
    }

    @Test
    void exportToPdf_generatesValidPdfDocument() {
        when(reportService.getOverview(any(), any(), any(), any())).thenReturn(sampleOverview());

        byte[] bytes = exportService.exportToPdf(10L, null, null, null);

        String header = new String(bytes, 0, Math.min(8, bytes.length), StandardCharsets.US_ASCII);
        assertTrue(header.startsWith("%PDF-"));
    }

    @Test
    void exportToPdf_includesVietnameseTextDailyStatsAndWorkload() throws Exception {
        when(reportService.getOverview(any(), any(), any(), any())).thenReturn(sampleOverview());

        byte[] bytes = exportService.exportToPdf(10L, null, null, null);

        try (com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(bytes)) {
            String text = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
            assertTrue(text.contains("GV01"));
            assertTrue(text.contains("2026-12-16"));
            assertFalse(text.contains("???"));
        }
    }
}
