package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.admin.dto.AuditFilterDTO;
import com.ess.modules.admin.dto.AuditLogDTO;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AuditLogExportServiceImpl implements AuditLogExportService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private final AuditLogService auditLogService;

    @Override
    public byte[] exportToExcel(AuditFilterDTO filter) {
        List<AuditLogDTO> logs = auditLogService.getAuditLogs(filter);
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("NhatKyThaoTac");
            String[] headers = {"ID", "Thời gian", "Mã người dùng", "Hành động", "Đối tượng", "Địa chỉ IP", "Trước thay đổi", "Sau thay đổi"};
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                headerRow.createCell(i).setCellValue(headers[i]);
            }
            int rowIdx = 1;
            for (AuditLogDTO log : logs) {
                Row row = sheet.createRow(rowIdx++);
                row.createCell(0).setCellValue(log.getId() != null ? log.getId() : 0);
                row.createCell(1).setCellValue(log.getCreatedAt() != null ? log.getCreatedAt().format(FMT) : "");
                row.createCell(2).setCellValue(log.getUserId() != null ? log.getUserId() : 0);
                row.createCell(3).setCellValue(safe(log.getAction()));
                row.createCell(4).setCellValue(safe(log.getTargetEntity()));
                row.createCell(5).setCellValue(safe(log.getIpAddress()));
                row.createCell(6).setCellValue(safe(log.getBeforeStateJson()));
                row.createCell(7).setCellValue(safe(log.getAfterStateJson()));
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể xuất báo cáo Excel nhật ký thao tác.");
        }
    }

    @Override
    public byte[] exportToPdf(AuditFilterDTO filter) {
        List<AuditLogDTO> logs = auditLogService.getAuditLogs(filter);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 24, 24, 28, 24);
            PdfWriter.getInstance(document, out);
            document.open();

            Paragraph title = new Paragraph("BÁO CÁO NHẬT KÝ THAO TÁC LỊCH THI - ĐẠI HỌC QUY NHƠN",
                    VietnamesePdfFontHelper.bold(14));
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(6f);
            document.add(title);

            Paragraph meta = new Paragraph("Tổng số bản ghi: " + logs.size(), VietnamesePdfFontHelper.regular(10));
            meta.setSpacingAfter(10f);
            document.add(meta);

            PdfPTable table = new PdfPTable(new float[]{0.8f, 2.2f, 1.2f, 2.2f, 2.2f, 1.8f, 3.6f});
            table.setWidthPercentage(100f);
            table.setHeaderRows(1);

            String[] headers = {"STT", "Thời gian", "User ID", "Hành động", "Đối tượng", "Địa chỉ IP", "Chi tiết thay đổi"};
            for (String h : headers) {
                PdfPCell cell = new PdfPCell(new Phrase(h, VietnamesePdfFontHelper.bold(9)));
                cell.setBackgroundColor(new Color(240, 240, 240));
                cell.setPadding(5f);
                table.addCell(cell);
            }

            int idx = 1;
            for (AuditLogDTO log : logs) {
                addCell(table, String.valueOf(idx++));
                addCell(table, log.getCreatedAt() != null ? log.getCreatedAt().format(FMT) : "-");
                addCell(table, log.getUserId() != null ? String.valueOf(log.getUserId()) : "-");
                addCell(table, safe(log.getAction()));
                addCell(table, safe(log.getTargetEntity()));
                addCell(table, safe(log.getIpAddress()));
                String diff = buildDiffSummary(log.getBeforeStateJson(), log.getAfterStateJson());
                addCell(table, diff);
            }

            document.add(table);
            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể xuất báo cáo PDF nhật ký thao tác.");
        }
    }

    private void addCell(PdfPTable table, String text) {
        PdfPCell cell = new PdfPCell(new Phrase(text != null ? text : "", VietnamesePdfFontHelper.regular(8.5f)));
        cell.setPadding(4f);
        table.addCell(cell);
    }

    private String buildDiffSummary(String before, String after) {
        String b = safe(before).trim();
        String a = safe(after).trim();
        String combined;
        if (b.isEmpty() && a.isEmpty()) {
            return "-";
        } else if (b.isEmpty()) {
            combined = "Sau: " + a;
        } else if (a.isEmpty()) {
            combined = "Trước: " + b;
        } else {
            combined = "Trước: " + b + " | Sau: " + a;
        }
        return combined.length() > 220 ? combined.substring(0, 217) + "..." : combined;
    }

    private String safe(String value) {
        return value != null ? value : "";
    }
}
