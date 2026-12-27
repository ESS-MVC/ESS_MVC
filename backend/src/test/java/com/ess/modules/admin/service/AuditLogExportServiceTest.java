package com.ess.modules.admin.service;

import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditLogExportServiceTest {

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private AuditLogExportServiceImpl exportService;

    @Test
    void exportToExcel_generatesValidXlsxPayload() {
        AuditLogDTO row = AuditLogDTO.builder()
                .id(1L)
                .userId(10L)
                .action("DRAG_DROP_MOVE")
                .targetEntity("ExamSession#501")
                .beforeStateJson("{\"room\":\"A101\"}")
                .afterStateJson("{\"room\":\"B201\"}")
                .ipAddress("127.0.0.1")
                .createdAt(LocalDateTime.of(2026, 12, 16, 9, 0))
                .build();
        when(auditLogService.getAuditLogs(any())).thenReturn(List.of(row));

        byte[] bytes = exportService.exportToExcel(new AuditFilterDTO());

        assertTrue(bytes.length > 100);
        // XLSX files are ZIP archives starting with 'PK'
        assertEquals('P', (char) bytes[0]);
        assertEquals('K', (char) bytes[1]);
    }

    @Test
    void exportToPdf_generatesValidPdfPayload() {
        when(auditLogService.getAuditLogs(any())).thenReturn(List.of());

        byte[] bytes = exportService.exportToPdf(new AuditFilterDTO());

        String header = new String(bytes, 0, Math.min(8, bytes.length), StandardCharsets.US_ASCII);
        assertTrue(header.startsWith("%PDF-"));
    }

    @Test
    void exportToPdf_containsVietnameseIpAndBeforeAfterDetails() throws Exception {
        AuditLogDTO row = AuditLogDTO.builder()
                .id(1L)
                .userId(10L)
                .action("Đánh giá ca thi")
                .targetEntity("Phòng A1.101 - Ca #1")
                .beforeStateJson("{\"phong\":\"A101\",\"nguoi\":\"Nguyễn Văn A\"}")
                .afterStateJson("{\"phong\":\"B201\",\"nguoi\":\"Trần Thị B\"}")
                .ipAddress("192.168.1.10")
                .createdAt(LocalDateTime.of(2026, 12, 16, 9, 0))
                .build();
        when(auditLogService.getAuditLogs(any())).thenReturn(List.of(row));

        byte[] bytes = exportService.exportToPdf(new AuditFilterDTO());

        try (com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(bytes)) {
            String text = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
            assertTrue(text.contains("Chi tiết thay đổi"), text);
            assertTrue(text.contains("Đánh giá ca thi"), text);
            assertTrue(text.contains("192.168.1.10"), text);
            assertTrue(text.contains("Trước:"), text);
            assertTrue(text.contains("Sau:"), text);
            assertTrue(text.contains("Nguyễn Văn A"), text);
            assertTrue(text.contains("Trần Thị B"), text);
        }
    }

    @Test
    void exportToPdf_supportsVietnameseUnicodeAndMoreThan45RowsAcrossMultiplePages() throws Exception {
        java.util.List<AuditLogDTO> manyLogs = new java.util.ArrayList<>();
        for (int i = 1; i <= 60; i++) {
            manyLogs.add(AuditLogDTO.builder()
                    .id((long) i)
                    .userId(10L)
                    .action("DRAG_DROP_MOVE")
                    .targetEntity("Phòng A1.101 - Ca #" + i)
                    .beforeStateJson("{\"phòng\":\"A101\"}")
                    .afterStateJson("{\"phòng\":\"B202\"}")
                    .ipAddress("127.0.0.1")
                    .createdAt(LocalDateTime.of(2026, 12, 16, 9, 0))
                    .build());
        }
        when(auditLogService.getAuditLogs(any())).thenReturn(manyLogs);

        byte[] bytes = exportService.exportToPdf(new AuditFilterDTO());

        try (com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(bytes)) {
            assertTrue(reader.getNumberOfPages() >= 2, "60 rows must span multiple PDF pages");
            String allText = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader)
                    .getTextFromPage(reader.getNumberOfPages());
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                allText += "\n" + new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(page);
            }
            assertTrue(allText.contains("Ca #60"));
        }
    }
}
