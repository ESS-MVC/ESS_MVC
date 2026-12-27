package com.ess.modules.student.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Xuất phiếu báo lịch thi cá nhân ra PDF. */
@Component
public class StudentExamPdfExporter {

    public byte[] export(StudentProfileDTO profile, List<StudentPersonalExamDTO> exams) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 28, 28, 28, 28);
            PdfWriter.getInstance(document, out);
            document.open();

            com.lowagie.text.Font schoolFont = VietnamesePdfFontHelper.bold(11);
            com.lowagie.text.Font titleFont = VietnamesePdfFontHelper.bold(14);
            com.lowagie.text.Font metaFont = VietnamesePdfFontHelper.regular(10);
            com.lowagie.text.Font metaBoldFont = VietnamesePdfFontHelper.bold(10);
            com.lowagie.text.Font headerFont = VietnamesePdfFontHelper.bold(8.5f, Color.WHITE);
            com.lowagie.text.Font cellFont = VietnamesePdfFontHelper.regular(8.5f);

            Paragraph headerLeft = new Paragraph("TRƯỜNG ĐẠI HỌC QUY NHƠN\nPHÒNG KHẢO THÍ & ĐẢM BẢO CHẤT LƯỢNG", schoolFont);
            headerLeft.setAlignment(Element.ALIGN_LEFT);
            document.add(headerLeft);

            Paragraph title = new Paragraph("PHIẾU BÁO LỊCH THI CÁ NHÂN", titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingBefore(8);
            title.setSpacingAfter(10);
            document.add(title);

            PdfPTable infoTable = new PdfPTable(4);
            infoTable.setWidthPercentage(100);
            infoTable.setWidths(new float[]{1.2f, 2.5f, 1.2f, 2.5f});
            infoTable.setSpacingAfter(10);
            addInfoPair(infoTable, "Họ và tên:",
                    StudentExamFormatPresenter.nullToEmpty(profile.getFullName()), metaBoldFont, metaFont);
            addInfoPair(infoTable, "MSSV:",
                    StudentExamFormatPresenter.nullToEmpty(profile.getMssv()), metaBoldFont, metaFont);
            addInfoPair(infoTable, "Lớp:",
                    StudentExamFormatPresenter.nullToEmpty(profile.getClassGroup()), metaBoldFont, metaFont);
            addInfoPair(infoTable, "Ngành:",
                    StudentExamFormatPresenter.nullToEmpty(profile.getMajor() != null
                            ? profile.getMajor() : profile.getFaculty()), metaBoldFont, metaFont);
            document.add(infoTable);

            PdfPTable table = new PdfPTable(10);
            table.setWidthPercentage(100);
            table.setWidths(new float[]{0.5f, 1.0f, 2.2f, 1.1f, 1.2f, 1.0f, 0.7f, 1.7f, 1.0f, 1.2f});

            List<String> pdfHeaders = List.of(
                    "STT", "Mã HP", "Tên môn học", "Ngày thi", "Ca thi",
                    "Phòng", "SL SV", "Giảng viên coi thi", "SBD", "Hình thức / Trạng thái"
            );
            for (String h : pdfHeaders) {
                PdfPCell cell = new PdfPCell(new Phrase(h, headerFont));
                cell.setBackgroundColor(new Color(30, 58, 95));
                cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                cell.setPadding(5);
                table.addCell(cell);
            }

            if (exams.isEmpty()) {
                PdfPCell emptyCell = new PdfPCell(new Phrase("Sinh viên chưa có lịch thi được công bố.", metaFont));
                emptyCell.setColspan(10);
                emptyCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                emptyCell.setPadding(12);
                table.addCell(emptyCell);
            } else {
                for (int i = 0; i < exams.size(); i++) {
                    StudentPersonalExamDTO exam = exams.get(i);
                    addBodyCell(table, String.valueOf(i + 1), cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, StudentExamFormatPresenter.nullToEmpty(exam.getSubjectCode()),
                            cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, StudentExamFormatPresenter.nullToEmpty(exam.getSubjectName()),
                            cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, StudentExamFormatPresenter.formatVnDate(exam.getExamDate()),
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, "Ca " + exam.getTimeSlot() + "\n"
                            + StudentExamFormatPresenter.nullToEmpty(exam.getTimeRange()),
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, StudentExamFormatPresenter.nullToEmpty(exam.getRoomCode()),
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, exam.getStudentCount() > 0 ? String.valueOf(exam.getStudentCount()) : "-",
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, StudentExamFormatPresenter.nullToEmpty(exam.getInvigilators()),
                            cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, StudentExamFormatPresenter.nullToEmpty(exam.getSbd()),
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, StudentExamFormatPresenter.formatExamFormat(exam.getExamFormat()) + " / "
                            + StudentExamFormatPresenter.formatStatusLabel(exam.getStatus()),
                            cellFont, Element.ALIGN_LEFT);
                }
            }
            com.lowagie.text.Font examNoteFont = VietnamesePdfFontHelper.bold(9);
            PdfPCell examNoteCell = new PdfPCell(new Phrase(StudentExamFormatPresenter.EXAM_NOTE, examNoteFont));
            examNoteCell.setColspan(10);
            examNoteCell.setHorizontalAlignment(Element.ALIGN_LEFT);
            examNoteCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            examNoteCell.setPadding(6);
            table.addCell(examNoteCell);
            document.add(table);

            Paragraph footer = new Paragraph(
                    "Ngày xuất: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")),
                    metaFont
            );
            footer.setSpacingBefore(10);
            document.add(footer);

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể xuất file PDF lịch thi cá nhân");
        }
    }

    private void addInfoPair(PdfPTable table, String label, String value,
                             com.lowagie.text.Font labelFont, com.lowagie.text.Font valueFont) {
        PdfPCell lCell = new PdfPCell(new Phrase(label, labelFont));
        lCell.setBorder(PdfPCell.NO_BORDER);
        lCell.setPadding(3);
        PdfPCell vCell = new PdfPCell(new Phrase(value.isBlank() ? "—" : value, valueFont));
        vCell.setBorder(PdfPCell.NO_BORDER);
        vCell.setPadding(3);
        table.addCell(lCell);
        table.addCell(vCell);
    }

    private void addBodyCell(PdfPTable table, String text, com.lowagie.text.Font font, int align) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setHorizontalAlignment(align);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(4);
        table.addCell(cell);
    }
}
