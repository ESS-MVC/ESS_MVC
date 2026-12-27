package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Xuất phiếu báo lịch coi thi cá nhân ra PDF. */
@Component
@RequiredArgsConstructor
public class DutyPdfExporter {

    private final FacultyNameResolver facultyNameResolver;

    public byte[] export(Invigilator inv, String teacherCode, List<TeacherDutyDTO> duties) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 28, 28, 28, 28);
            PdfWriter.getInstance(document, out);
            document.open();

            Font schoolFont = VietnamesePdfFontHelper.bold(11);
            Font titleFont = VietnamesePdfFontHelper.bold(14);
            Font metaFont = VietnamesePdfFontHelper.regular(10);
            Font metaBoldFont = VietnamesePdfFontHelper.bold(10);
            Font headerFont = VietnamesePdfFontHelper.bold(8.5f, Color.WHITE);
            Font cellFont = VietnamesePdfFontHelper.regular(8.5f);

            Paragraph headerLeft = new Paragraph("TRƯỜNG ĐẠI HỌC QUY NHƠN\nPHÒNG KHẢO THÍ & ĐẢM BẢO CHẤT LƯỢNG", schoolFont);
            headerLeft.setAlignment(Element.ALIGN_LEFT);
            document.add(headerLeft);

            Paragraph title = new Paragraph("PHIẾU BÁO LỊCH COI THI CÁ NHÂN", titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingBefore(8);
            title.setSpacingAfter(10);
            document.add(title);

            PdfPTable infoTable = new PdfPTable(4);
            infoTable.setWidthPercentage(100);
            infoTable.setWidths(new float[]{1.2f, 2.5f, 1.2f, 2.5f});
            infoTable.setSpacingAfter(10);
            addInfoPair(infoTable, "Họ và tên:", inv != null ? DutyFormats.nullToEmpty(inv.getFullName()) : teacherCode,
                    metaBoldFont, metaFont);
            addInfoPair(infoTable, "Mã GV:", inv != null ? DutyFormats.nullToEmpty(inv.getTeacherCode()) : teacherCode,
                    metaBoldFont, metaFont);
            addInfoPair(infoTable, "Đơn vị/Khoa:", inv != null ? facultyNameResolver.resolve(inv.getFacultyId()) : "",
                    metaBoldFont, metaFont);
            addInfoPair(infoTable, "Liên hệ:", inv != null
                            ? DutyFormats.joinContact(inv.getPhone(), inv.getEmail()) : "",
                    metaBoldFont, metaFont);
            document.add(infoTable);

            PdfPTable table = new PdfPTable(9);
            table.setWidthPercentage(100);
            table.setWidths(new float[]{0.5f, 1.0f, 2.2f, 1.1f, 1.3f, 1.4f, 0.7f, 3.0f, 1.2f});

            List<String> pdfHeaders = List.of(
                    "STT", "Mã HP", "Tên môn học", "Ngày thi", "Ca thi / Giờ thi",
                    "Phòng / Tòa nhà", "SL SV", "Cán bộ cùng coi thi", "Trạng thái"
            );
            for (String h : pdfHeaders) {
                PdfPCell cell = new PdfPCell(new Phrase(h, headerFont));
                cell.setBackgroundColor(new Color(30, 58, 95));
                cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                cell.setPadding(5);
                table.addCell(cell);
            }

            if (duties.isEmpty()) {
                PdfPCell emptyCell = new PdfPCell(new Phrase("Giảng viên chưa có lịch coi thi.", metaFont));
                emptyCell.setColspan(9);
                emptyCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                emptyCell.setPadding(12);
                table.addCell(emptyCell);
            } else {
                for (int i = 0; i < duties.size(); i++) {
                    TeacherDutyDTO d = duties.get(i);
                    addBodyCell(table, String.valueOf(i + 1), cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, DutyFormats.nullToEmpty(d.getSubjectCode()), cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, DutyFormats.nullToEmpty(d.getSubjectName()), cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, DutyFormats.formatVnDate(d.getExamDate()), cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, "Ca " + d.getTimeSlot() + " (" + DutyFormats.nullToEmpty(d.getTimeRange()) + ")",
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, DutyFormats.joinContact(d.getRoomCode(), d.getBuilding()),
                            cellFont, Element.ALIGN_CENTER);
                    addBodyCell(table, (d.getStudentCount() > 0 ? d.getStudentCount() : "-") + "", cellFont,
                            Element.ALIGN_CENTER);
                    addBodyCell(table, DutyFormats.formatCoProctor(d), cellFont, Element.ALIGN_LEFT);
                    addBodyCell(table, DutyFormats.nullToEmpty(d.getStatusLabel()), cellFont, Element.ALIGN_CENTER);
                }
            }
            document.add(table);

            Paragraph footer = new Paragraph(
                    "Ngày xuất: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                            + " — Giảng viên có mặt trước giờ coi thi 15 phút.",
                    metaFont
            );
            footer.setSpacingBefore(10);
            document.add(footer);

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể xuất file PDF lịch coi thi cá nhân");
        }
    }

    private void addInfoPair(PdfPTable table, String label, String value, Font labelFont, Font valueFont) {
        PdfPCell labelCell = new PdfPCell(new Phrase(label, labelFont));
        labelCell.setBorder(0);
        labelCell.setPadding(3);
        table.addCell(labelCell);

        PdfPCell valueCell = new PdfPCell(new Phrase(DutyFormats.nullToEmpty(value), valueFont));
        valueCell.setBorder(0);
        valueCell.setPadding(3);
        table.addCell(valueCell);
    }

    private void addBodyCell(PdfPTable table, String value, Font font, int alignment) {
        PdfPCell cell = new PdfPCell(new Phrase(DutyFormats.nullToEmpty(value), font));
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setPadding(4);
        table.addCell(cell);
    }
}
