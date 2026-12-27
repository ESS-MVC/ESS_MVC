package com.ess.modules.report.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.report.dto.*;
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
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ReportExportServiceImpl implements ReportExportService {

    private final ReportService reportService;

    @Override
    public byte[] exportToExcel(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate) {
        ReportOverviewDTO overview = reportService.getOverview(scheduleId, building, fromDate, toDate);
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeSummarySheet(workbook.createSheet("TongQuan"), overview);
            writeBuildingSheet(workbook.createSheet("ToaNha"), overview.getBuildingStats());
            writeDailySheet(workbook.createSheet("CaTheoNgay"), overview.getDailySlotStats());
            writeWorkloadSheet(workbook.createSheet("TaiGiangVien"), overview.getInvigilatorWorkload());
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể xuất báo cáo thống kê định dạng Excel.");
        }
    }

    @Override
    public byte[] exportToPdf(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate) {
        ReportOverviewDTO overview = reportService.getOverview(scheduleId, building, fromDate, toDate);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4, 30, 30, 32, 30);
            PdfWriter.getInstance(document, out);
            document.open();

            Paragraph title = new Paragraph("BÁO CÁO THỐNG KÊ KỲ THI - TRƯỜNG ĐẠI HỌC QUY NHƠN",
                    VietnamesePdfFontHelper.bold(14));
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(6f);
            document.add(title);

            Paragraph termLine = new Paragraph("Học kỳ: " + safe(overview.getAcademicTerm()),
                    VietnamesePdfFontHelper.regular(10));
            termLine.setAlignment(Element.ALIGN_CENTER);
            termLine.setSpacingAfter(12f);
            document.add(termLine);

            addSectionTitle(document, "1. Tổng quan kỳ thi");
            PdfPTable summaryTable = createPdfTable(new float[]{3.2f, 1.8f}, new String[]{"Chỉ số", "Giá trị"});
            addPdfRow(summaryTable, "Tổng số ca thi", String.valueOf(overview.getTotalSessions()));
            addPdfRow(summaryTable, "Tổng lượt thí sinh", String.valueOf(overview.getTotalStudentTurns()));
            addPdfRow(summaryTable, "Phòng sử dụng / Tổng phòng mở",
                    overview.getUsedRoomsCount() + " / " + overview.getTotalActiveRoomsCount());
            addPdfRow(summaryTable, "Tỷ lệ lấp đầy phòng trung bình", overview.getAverageRoomUtilization() + "%");
            addPdfRow(summaryTable, "Ca phòng lý thuyết", String.valueOf(overview.getTheorySessionsCount()));
            addPdfRow(summaryTable, "Ca phòng thực hành/máy tính", String.valueOf(overview.getLabSessionsCount()));
            addPdfRow(summaryTable, "Trong đó: ca phòng TH (LAB)", String.valueOf(overview.getPracticalLabSessionsCount()));
            addPdfRow(summaryTable, "Trong đó: ca phòng máy tính", String.valueOf(overview.getComputerRoomSessionsCount()));
            addPdfRow(summaryTable, "Ca phòng vẽ", String.valueOf(overview.getDrawingSessionsCount()));
            addPdfRow(summaryTable, "Ca phòng khác/chưa xác định", String.valueOf(overview.getOtherRoomSessionsCount()));
            addPdfRow(summaryTable, "Giảng viên hoạt động / Độ lệch tải",
                    overview.getActiveInvigilatorsCount() + " GV (độ lệch " + overview.getInvigilatorLoadDeviation() + ")");
            document.add(summaryTable);

            addSectionTitle(document, "2. Thống kê sử dụng theo Tòa nhà");
            PdfPTable bTable = createPdfTable(
                    new float[]{2.0f, 1.2f, 1.2f, 1.3f, 1.3f},
                    new String[]{"Tòa nhà", "Phòng dùng", "Số ca thi", "Tổng chỗ", "Lấp đầy TB (%)"});
            for (BuildingUtilizationDTO b : safeList(overview.getBuildingStats())) {
                addPdfRow(bTable, safe(b.getBuilding()), String.valueOf(b.getUsedRooms()),
                        String.valueOf(b.getTotalSessions()), String.valueOf(b.getTotalCapacity()),
                        b.getAverageUtilization() + "%");
            }
            document.add(bTable);

            addSectionTitle(document, "3. Phân bổ ca thi theo ngày");
            PdfPTable dTable = createPdfTable(
                    new float[]{1.8f, 0.8f, 0.8f, 0.8f, 0.8f, 1.0f, 1.2f},
                    new String[]{"Ngày thi", "Ca 1", "Ca 2", "Ca 3", "Ca 4", "Tổng ca", "Thí sinh"});
            for (DailySlotStatDTO d : safeList(overview.getDailySlotStats())) {
                addPdfRow(dTable, d.getExamDate() != null ? d.getExamDate().toString() : "",
                        String.valueOf(d.getSlot1Count()), String.valueOf(d.getSlot2Count()),
                        String.valueOf(d.getSlot3Count()), String.valueOf(d.getSlot4Count()),
                        String.valueOf(d.getTotalSessions()), String.valueOf(d.getTotalStudents()));
            }
            document.add(dTable);

            addSectionTitle(document, "4. Tải phân công Giảng viên coi thi");
            PdfPTable wTable = createPdfTable(
                    new float[]{1.3f, 2.5f, 1.0f, 1.0f, 1.0f, 1.4f},
                    new String[]{"Mã GV", "Họ và tên", "Số ca", "Định mức", "Tải (%)", "Trạng thái"});
            for (InvigilatorWorkloadDTO w : safeList(overview.getInvigilatorWorkload())) {
                addPdfRow(wTable, safe(w.getTeacherCode()), safe(w.getFullName()),
                        String.valueOf(w.getAssignedSessions()), String.valueOf(w.getMaxDutySlots()),
                        w.getLoadPercentage() + "%", safe(w.getWorkloadStatus()));
            }
            document.add(wTable);

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể xuất báo cáo thống kê định dạng PDF.");
        }
    }

    private void writeSummarySheet(Sheet sheet, ReportOverviewDTO overview) {
        String[][] rows = {
                {"Chỉ số", "Giá trị"},
                {"Học kỳ", safe(overview.getAcademicTerm())},
                {"Tổng số ca thi", String.valueOf(overview.getTotalSessions())},
                {"Tổng lượt thí sinh", String.valueOf(overview.getTotalStudentTurns())},
                {"Phòng đã sử dụng / Tổng phòng mở", overview.getUsedRoomsCount() + " / " + overview.getTotalActiveRoomsCount()},
                {"Tỷ lệ lấp đầy phòng trung bình (%)", String.valueOf(overview.getAverageRoomUtilization())},
                {"Số ca phòng lý thuyết", String.valueOf(overview.getTheorySessionsCount())},
                {"Số ca phòng thực hành/máy tính", String.valueOf(overview.getLabSessionsCount())},
                    {"Trong đó: số ca phòng TH (LAB)", String.valueOf(overview.getPracticalLabSessionsCount())},
                    {"Trong đó: số ca phòng máy tính", String.valueOf(overview.getComputerRoomSessionsCount())},
                {"Số ca phòng vẽ", String.valueOf(overview.getDrawingSessionsCount())},
                {"Số ca phòng khác/chưa xác định", String.valueOf(overview.getOtherRoomSessionsCount())},
                {"Số giảng viên hoạt động", String.valueOf(overview.getActiveInvigilatorsCount())},
                {"Độ lệch phân bổ ca coi thi", String.valueOf(overview.getInvigilatorLoadDeviation())}
        };
        for (int i = 0; i < rows.length; i++) {
            Row r = sheet.createRow(i);
            r.createCell(0).setCellValue(rows[i][0]);
            r.createCell(1).setCellValue(rows[i][1]);
        }
    }

    private void writeBuildingSheet(Sheet sheet, List<BuildingUtilizationDTO> stats) {
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("Tòa nhà");
        header.createCell(1).setCellValue("Số phòng sử dụng");
        header.createCell(2).setCellValue("Tổng số ca thi");
        header.createCell(3).setCellValue("Tổng sức chứa");
        header.createCell(4).setCellValue("Tỷ lệ lấp đầy TB (%)");
        int idx = 1;
        for (BuildingUtilizationDTO item : safeList(stats)) {
            Row r = sheet.createRow(idx++);
            r.createCell(0).setCellValue(safe(item.getBuilding()));
            r.createCell(1).setCellValue(item.getUsedRooms());
            r.createCell(2).setCellValue(item.getTotalSessions());
            r.createCell(3).setCellValue(item.getTotalCapacity());
            r.createCell(4).setCellValue(item.getAverageUtilization());
        }
    }

    private void writeDailySheet(Sheet sheet, List<DailySlotStatDTO> stats) {
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("Ngày thi");
        header.createCell(1).setCellValue("Ca 1");
        header.createCell(2).setCellValue("Ca 2");
        header.createCell(3).setCellValue("Ca 3");
        header.createCell(4).setCellValue("Ca 4");
        header.createCell(5).setCellValue("Tổng số ca");
        header.createCell(6).setCellValue("Tổng thí sinh");
        int idx = 1;
        for (DailySlotStatDTO item : safeList(stats)) {
            Row r = sheet.createRow(idx++);
            r.createCell(0).setCellValue(item.getExamDate() != null ? item.getExamDate().toString() : "");
            r.createCell(1).setCellValue(item.getSlot1Count());
            r.createCell(2).setCellValue(item.getSlot2Count());
            r.createCell(3).setCellValue(item.getSlot3Count());
            r.createCell(4).setCellValue(item.getSlot4Count());
            r.createCell(5).setCellValue(item.getTotalSessions());
            r.createCell(6).setCellValue(item.getTotalStudents());
        }
    }

    private void writeWorkloadSheet(Sheet sheet, List<InvigilatorWorkloadDTO> workload) {
        Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("Mã giảng viên");
        header.createCell(1).setCellValue("Họ và tên");
        header.createCell(2).setCellValue("Số ca được phân");
        header.createCell(3).setCellValue("Định mức tối đa");
        header.createCell(4).setCellValue("Tỷ lệ tải (%)");
        header.createCell(5).setCellValue("Trạng thái");
        int idx = 1;
        for (InvigilatorWorkloadDTO item : safeList(workload)) {
            Row r = sheet.createRow(idx++);
            r.createCell(0).setCellValue(safe(item.getTeacherCode()));
            r.createCell(1).setCellValue(safe(item.getFullName()));
            r.createCell(2).setCellValue(item.getAssignedSessions());
            r.createCell(3).setCellValue(item.getMaxDutySlots());
            r.createCell(4).setCellValue(item.getLoadPercentage());
            r.createCell(5).setCellValue(safe(item.getWorkloadStatus()));
        }
    }

    private void addSectionTitle(Document document, String text) throws Exception {
        Paragraph p = new Paragraph(text, VietnamesePdfFontHelper.bold(11));
        p.setSpacingBefore(10f);
        p.setSpacingAfter(4f);
        document.add(p);
    }

    private PdfPTable createPdfTable(float[] widths, String[] headers) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100f);
        table.setHeaderRows(1);
        table.setSpacingAfter(6f);
        for (String h : headers) {
            PdfPCell cell = new PdfPCell(new Phrase(h, VietnamesePdfFontHelper.bold(9)));
            cell.setBackgroundColor(new Color(240, 240, 240));
            cell.setPadding(4.5f);
            table.addCell(cell);
        }
        return table;
    }

    private void addPdfRow(PdfPTable table, String... values) {
        for (String v : values) {
            PdfPCell cell = new PdfPCell(new Phrase(v != null ? v : "", VietnamesePdfFontHelper.regular(8.5f)));
            cell.setPadding(4f);
            table.addCell(cell);
        }
    }

    private <T> List<T> safeList(List<T> list) {
        return list != null ? list : List.of();
    }

    private String safe(String value) {
        return value != null ? value : "";
    }
}
