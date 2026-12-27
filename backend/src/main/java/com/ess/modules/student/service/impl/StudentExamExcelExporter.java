package com.ess.modules.student.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/** Xuất lịch thi cá nhân ra Excel (.xlsx). */
@Component
public class StudentExamExcelExporter {

    private static final List<String> EXCEL_HEADERS = List.of(
            "STT", "SBD", "Mã HP", "Tên học phần", "Ngày thi",
            "Ca thi", "Giờ thi", "Phòng thi", "Tòa nhà", "Ghế số", "Trạng thái"
    );

    public byte[] export(List<StudentPersonalExamDTO> exams) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("LichThiCaNhan");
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

            for (int i = 0; i < exams.size(); i++) {
                StudentPersonalExamDTO exam = exams.get(i);
                Row row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(i + 1);
                row.createCell(1).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getSbd()));
                row.createCell(2).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getSubjectCode()));
                row.createCell(3).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getSubjectName()));
                row.createCell(4).setCellValue(StudentExamFormatPresenter.formatVnDate(exam.getExamDate()));
                row.createCell(5).setCellValue("Ca " + exam.getTimeSlot());
                row.createCell(6).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getTimeRange()));
                row.createCell(7).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getRoomCode()));
                row.createCell(8).setCellValue(StudentExamFormatPresenter.nullToEmpty(exam.getBuilding()));
                row.createCell(9).setCellValue(exam.getSeatNumber() > 0 ? String.valueOf(exam.getSeatNumber()) : "");
                row.createCell(10).setCellValue(StudentExamFormatPresenter.formatStatusLabel(exam.getStatus()));
            }

            int noteRowIndex = exams.size() + 1;
            Row noteRow = sheet.createRow(noteRowIndex);
            Cell noteCell = noteRow.createCell(0);
            noteCell.setCellValue(StudentExamFormatPresenter.EXAM_NOTE);
            CellStyle noteStyle = workbook.createCellStyle();
            Font noteFont = workbook.createFont();
            noteFont.setBold(true);
            noteStyle.setFont(noteFont);
            noteCell.setCellStyle(noteStyle);
            sheet.addMergedRegion(new CellRangeAddress(
                    noteRowIndex, noteRowIndex, 0, EXCEL_HEADERS.size() - 1));

            for (int i = 0; i < EXCEL_HEADERS.size(); i++) {
                sheet.autoSizeColumn(i);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể xuất file Excel lịch thi cá nhân");
        }
    }
}
