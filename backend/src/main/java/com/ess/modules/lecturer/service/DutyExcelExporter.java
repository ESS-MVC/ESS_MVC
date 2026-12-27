package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/** Xuất lịch coi thi cá nhân ra file Excel (.xlsx). */
@Component
public class DutyExcelExporter {

    private static final List<String> EXCEL_HEADERS = List.of(
            "STT", "Ngày thi", "Ca thi", "Giờ thi", "Mã HP",
            "Tên học phần", "Phòng thi", "Tòa nhà", "Số lượng SV",
            "Giám thị phối hợp", "Mã GV", "Đơn vị/Khoa", "SĐT", "Email", "Trạng thái"
    );

    public byte[] export(List<TeacherDutyDTO> duties) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("LichCoiThiCaNhan");
            CellStyle headerStyle = workbook.createCellStyle();
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < EXCEL_HEADERS.size(); i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(EXCEL_HEADERS.get(i));
                cell.setCellStyle(headerStyle);
            }

            for (int i = 0; i < duties.size(); i++) {
                TeacherDutyDTO d = duties.get(i);
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(i + 1);
                row.createCell(1).setCellValue(DutyFormats.formatVnDate(d.getExamDate()));
                row.createCell(2).setCellValue("Ca " + d.getTimeSlot());
                row.createCell(3).setCellValue(DutyFormats.nullToEmpty(d.getTimeRange()));
                row.createCell(4).setCellValue(DutyFormats.nullToEmpty(d.getSubjectCode()));
                row.createCell(5).setCellValue(DutyFormats.nullToEmpty(d.getSubjectName()));
                row.createCell(6).setCellValue(DutyFormats.nullToEmpty(d.getRoomCode()));
                row.createCell(7).setCellValue(DutyFormats.nullToEmpty(d.getBuilding()));
                row.createCell(8).setCellValue(d.getStudentCount());
                row.createCell(9).setCellValue(DutyFormats.joinCoProctorNames(d));
                row.createCell(10).setCellValue(DutyFormats.nullToEmpty(d.getCoProctorCode()));
                row.createCell(11).setCellValue(DutyFormats.nullToEmpty(d.getCoProctorDepartment()));
                row.createCell(12).setCellValue(DutyFormats.nullToEmpty(d.getCoProctorPhone()));
                row.createCell(13).setCellValue(DutyFormats.nullToEmpty(d.getCoProctorEmail()));
                row.createCell(14).setCellValue(DutyFormats.nullToEmpty(d.getStatusLabel()));
            }

            for (int i = 0; i < EXCEL_HEADERS.size(); i++) {
                sheet.autoSizeColumn(i);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể xuất file Excel lịch coi thi cá nhân");
        }
    }
}
