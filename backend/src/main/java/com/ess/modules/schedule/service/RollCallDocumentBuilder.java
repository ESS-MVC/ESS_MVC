package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.Collator;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class RollCallDocumentBuilder {

    static final String[] HEADERS = {
            "STT", "MSSV", "SBD", "Họ và tên", "Lớp",
            "Môn thi", "Ngày thi", "Ca thi", "Phòng thi", "Ký tên"
    };

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter SHEET_DATE_FORMATTER = DateTimeFormatter.ofPattern("ddMM");

    public record RollCallRow(
            int stt,
            String mssv,
            String sbd,
            String fullName,
            String classGroup,
            String subjectDisplay,
            String examDate,
            String timeSlotLabel,
            String roomCode
    ) {
    }

    public record RollCallDocumentData(
            String academicTerm,
            String subjectCode,
            String subjectName,
            String examDate,
            String shortDate,
            int timeSlot,
            String timeSlotLabel,
            String roomCode,
            String building,
            List<RollCallRow> rows
    ) {
    }

    public RollCallDocumentData prepareData(ExamSession session) {
        return prepareData(session, Map.of());
    }

    public RollCallDocumentData prepareData(ExamSession session, Map<Integer, ExamSlotConfig> slotConfigs) {
        return prepareData(session,slotConfigs,true);
    }

    /** Legacy exports are pure reads; never invent an SBD that was not stored. */
    public RollCallDocumentData prepareData(ExamSession session, Map<Integer, ExamSlotConfig> slotConfigs, boolean allowPreviewSbd) {
        if (session == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Không có thông tin ca thi để xuất bảng điểm danh.");
        }
        Room room = session.getRoom();
        if (room == null || room.getRoomCode() == null || room.getRoomCode().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Ca thi chưa được phân công phòng thi nên không thể xuất bảng điểm danh.");
        }

        List<StudentRegistration> rawRegistrations = session.getRegistrations();
        if (rawRegistrations == null || rawRegistrations.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Phòng thi " + room.getRoomCode() + " chưa có danh sách thí sinh để xuất bảng điểm danh.");
        }

        List<StudentRegistration> deduplicated = deduplicateByMssv(rawRegistrations);
        List<StudentRegistration> sorted = sortVietnameseAZ(deduplicated);

        Subject subject = session.getSubject();
        String subjectCode = subject != null && subject.getSubjectCode() != null ? subject.getSubjectCode().trim() : "";
        String subjectName = subject != null && subject.getSubjectName() != null ? subject.getSubjectName().trim() : "";
        String subjectDisplay = buildSubjectDisplay(subjectCode, subjectName);
        String examDate = session.getExamDate() != null ? session.getExamDate().format(DATE_FORMATTER) : "";
        String shortDate = session.getExamDate() != null ? session.getExamDate().format(SHEET_DATE_FORMATTER) : "";
        String timeSlotLabel = formatTimeSlot(session.getTimeSlot(), session.getDurationMinutes(), slotConfigs);
        String roomCode = room.getRoomCode().trim();
        String cleanRoomCode = roomCode.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        String sbdPrefix = cleanRoomCode.isEmpty() ? "P00" : cleanRoomCode;
        String academicTerm = session.getExamSchedule() != null && session.getExamSchedule().getAcademicTerm() != null
                ? session.getExamSchedule().getAcademicTerm().trim()
                : "";

        // Pre-register all existing SBDs so fallback generation never collides with assigned codes
        Set<String> usedSbds = new HashSet<>();
        for (StudentRegistration reg : sorted) {
            if (reg.getSbd() != null && !reg.getSbd().isBlank()) {
                usedSbds.add(reg.getSbd().trim().toUpperCase(Locale.ROOT));
            }
        }

        List<RollCallRow> rows = new ArrayList<>(sorted.size());
        int stt = 1;
        int nextSeq = 1;
        for (StudentRegistration reg : sorted) {
            String sbd;
            if (reg.getSbd() != null && !reg.getSbd().isBlank()) {
                sbd = reg.getSbd().trim();
            } else if (!allowPreviewSbd) {
                sbd = "";
            } else {
                String candidate;
                do {
                    candidate = String.format("%s-%03d", sbdPrefix, nextSeq++);
                } while (!usedSbds.add(candidate.toUpperCase(Locale.ROOT)));
                sbd = candidate;
            }
            rows.add(new RollCallRow(
                    stt,
                    safe(reg.getMssv()),
                    sbd,
                    safe(reg.getFullName()),
                    safe(reg.getClassGroup()),
                    subjectDisplay,
                    examDate,
                    timeSlotLabel,
                    roomCode
            ));
            stt++;
        }

        return new RollCallDocumentData(
                academicTerm,
                subjectCode,
                subjectName,
                examDate,
                shortDate,
                session.getTimeSlot(),
                timeSlotLabel,
                roomCode,
                safe(room.getBuilding()),
                rows
        );
    }

    public byte[] buildExcel(RollCallDocumentData data) {
        return buildExcel(List.of(data));
    }

    public byte[] buildExcel(List<RollCallDocumentData> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Không có dữ liệu ca thi để xuất bảng điểm danh Excel.");
        }
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Font titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 13);

            org.apache.poi.ss.usermodel.Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());

            CellStyle titleStyle = workbook.createCellStyle();
            titleStyle.setFont(titleFont);
            titleStyle.setAlignment(HorizontalAlignment.CENTER);

            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            applyThinBorders(headerStyle);

            CellStyle dataStyle = workbook.createCellStyle();
            dataStyle.setVerticalAlignment(VerticalAlignment.CENTER);
            applyThinBorders(dataStyle);

            CellStyle centerStyle = workbook.createCellStyle();
            centerStyle.cloneStyleFrom(dataStyle);
            centerStyle.setAlignment(HorizontalAlignment.CENTER);

            Set<String> usedSheetNames = new HashSet<>();
            boolean multiSession = sessions.size() > 1;
            for (RollCallDocumentData data : sessions) {
                String sheetName = buildUniqueSheetName(data, multiSession, usedSheetNames);
                Sheet sheet = workbook.createSheet(sheetName);
                populateExcelSheet(sheet, data, titleStyle, headerStyle, dataStyle, centerStyle);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể tạo file Excel bảng điểm danh: " + e.getMessage());
        }
    }

    public byte[] buildPdf(RollCallDocumentData data) {
        return buildPdf(List.of(data));
    }

    public byte[] buildPdf(List<RollCallDocumentData> sessions) {
        if (sessions == null || sessions.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Không có dữ liệu ca thi để xuất bảng điểm danh PDF.");
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 24, 24, 28, 28);
            PdfWriter.getInstance(document, out);
            document.open();

            Font schoolFont = VietnamesePdfFontHelper.bold(11);
            Font titleFont = VietnamesePdfFontHelper.bold(14);
            Font metaFont = VietnamesePdfFontHelper.regular(10);
            Font tableHeaderFont = VietnamesePdfFontHelper.bold(9, Color.WHITE);
            Font cellFont = VietnamesePdfFontHelper.regular(9);
            Font signFont = VietnamesePdfFontHelper.bold(9.5f);

            for (int idx = 0; idx < sessions.size(); idx++) {
                if (idx > 0) {
                    document.newPage();
                }
                appendPdfSessionSection(document, sessions.get(idx), schoolFont, titleFont, metaFont,
                        tableHeaderFont, cellFont, signFont);
            }

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể tạo file PDF bảng điểm danh: " + e.getMessage());
        }
    }

    private void populateExcelSheet(
            Sheet sheet,
            RollCallDocumentData data,
            CellStyle titleStyle,
            CellStyle headerStyle,
            CellStyle dataStyle,
            CellStyle centerStyle
    ) {
        Row titleRow = sheet.createRow(0);
        Cell titleCell = titleRow.createCell(0);
        titleCell.setCellValue("BẢNG ĐIỂM DANH PHÒNG THI - PHÒNG " + data.roomCode());
        titleCell.setCellStyle(titleStyle);
        sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, HEADERS.length - 1));

        Row metaRow1 = sheet.createRow(1);
        metaRow1.createCell(0).setCellValue("Học kỳ: " + data.academicTerm()
                + " | Môn thi: " + buildSubjectDisplay(data.subjectCode(), data.subjectName()));
        sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, HEADERS.length - 1));

        Row metaRow2 = sheet.createRow(2);
        metaRow2.createCell(0).setCellValue("Ngày thi: " + data.examDate()
                + " | " + data.timeSlotLabel()
                + " | Phòng thi: " + data.roomCode()
                + (data.building().isEmpty() ? "" : " (Tòa " + data.building() + ")")
                + " | Sĩ số: " + data.rows().size());
        sheet.addMergedRegion(new CellRangeAddress(2, 2, 0, HEADERS.length - 1));

        Row headerRow = sheet.createRow(4);
        headerRow.setHeightInPoints(24);
        for (int i = 0; i < HEADERS.length; i++) {
            Cell cell = headerRow.createCell(i);
            cell.setCellValue(HEADERS[i]);
            cell.setCellStyle(headerStyle);
        }

        int rowIdx = 5;
        for (RollCallRow item : data.rows()) {
            Row row = sheet.createRow(rowIdx++);
            row.setHeightInPoints(22);

            setCell(row, 0, String.valueOf(item.stt()), centerStyle);
            setCell(row, 1, item.mssv(), centerStyle);
            setCell(row, 2, item.sbd(), centerStyle);
            setCell(row, 3, item.fullName(), dataStyle);
            setCell(row, 4, item.classGroup(), centerStyle);
            setCell(row, 5, item.subjectDisplay(), dataStyle);
            setCell(row, 6, item.examDate(), centerStyle);
            setCell(row, 7, item.timeSlotLabel(), centerStyle);
            setCell(row, 8, item.roomCode(), centerStyle);
            setCell(row, 9, "", centerStyle);
        }

        Row signRow = sheet.createRow(rowIdx + 1);
        signRow.createCell(1).setCellValue("Cán bộ coi thi 1 (Ký, ghi rõ họ tên)");
        signRow.createCell(6).setCellValue("Cán bộ coi thi 2 (Ký, ghi rõ họ tên)");

        int[] widths = {6, 15, 14, 28, 14, 30, 14, 20, 12, 16};
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
        }
    }

    private void appendPdfSessionSection(
            Document document,
            RollCallDocumentData data,
            Font schoolFont,
            Font titleFont,
            Font metaFont,
            Font tableHeaderFont,
            Font cellFont,
            Font signFont
    ) throws Exception {
        Paragraph school = new Paragraph("TRƯỜNG ĐẠI HỌC QUY NHƠN — PHÒNG KHẢO THÍ & ĐẢM BẢO CHẤT LƯỢNG", schoolFont);
        school.setAlignment(Element.ALIGN_CENTER);
        document.add(school);

        Paragraph title = new Paragraph("BẢNG ĐIỂM DANH PHÒNG THI", titleFont);
        title.setAlignment(Element.ALIGN_CENTER);
        title.setSpacingBefore(4);
        title.setSpacingAfter(8);
        document.add(title);

        Paragraph meta1 = new Paragraph(
                "Học kỳ: " + data.academicTerm()
                        + "    |    Môn thi: " + buildSubjectDisplay(data.subjectCode(), data.subjectName()),
                metaFont
        );
        meta1.setSpacingAfter(3);
        document.add(meta1);

        Paragraph meta2 = new Paragraph(
                "Ngày thi: " + data.examDate()
                        + "    |    " + data.timeSlotLabel()
                        + "    |    Phòng thi: " + data.roomCode()
                        + (data.building().isEmpty() ? "" : " (Tòa " + data.building() + ")")
                        + "    |    Tổng số thí sinh: " + data.rows().size(),
                metaFont
        );
        meta2.setSpacingAfter(10);
        document.add(meta2);

        PdfPTable table = new PdfPTable(HEADERS.length);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{4.5f, 11f, 9.5f, 19f, 9.5f, 18.5f, 9f, 10f, 7f, 10f});
        table.setHeaderRows(1);

        Color headerBg = new Color(31, 78, 120);
        for (String header : HEADERS) {
            PdfPCell cell = new PdfPCell(new Phrase(header, tableHeaderFont));
            cell.setBackgroundColor(headerBg);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            cell.setPadding(6);
            table.addCell(cell);
        }

        Color zebraBg = new Color(245, 248, 252);
        for (int i = 0; i < data.rows().size(); i++) {
            RollCallRow item = data.rows().get(i);
            Color rowBg = (i % 2 == 1) ? zebraBg : Color.WHITE;
            addPdfCell(table, String.valueOf(item.stt()), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.mssv(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.sbd(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.fullName(), cellFont, Element.ALIGN_LEFT, rowBg);
            addPdfCell(table, item.classGroup(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.subjectDisplay(), cellFont, Element.ALIGN_LEFT, rowBg);
            addPdfCell(table, item.examDate(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.timeSlotLabel(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, item.roomCode(), cellFont, Element.ALIGN_CENTER, rowBg);
            addPdfCell(table, "", cellFont, Element.ALIGN_CENTER, rowBg);
        }

        document.add(table);

        PdfPTable signTable = new PdfPTable(2);
        signTable.setWidthPercentage(100);
        signTable.setSpacingBefore(18);
        addSignatureCell(signTable, "Cán bộ coi thi 1\n(Ký và ghi rõ họ tên)", signFont);
        addSignatureCell(signTable, "Cán bộ coi thi 2\n(Ký và ghi rõ họ tên)", signFont);
        document.add(signTable);
    }

    private String buildUniqueSheetName(RollCallDocumentData data, boolean multiSession, Set<String> usedNames) {
        String roomPart = sanitizeSheetName(data.roomCode(), 12);
        String base;
        if (!multiSession) {
            base = "DiemDanh_" + roomPart;
        } else {
            String datePart = data.shortDate().isEmpty() ? "" : "_" + data.shortDate();
            base = roomPart + datePart + "_Ca" + data.timeSlot();
        }
        String truncatedBase = base.substring(0, Math.min(31, base.length()));
        if (usedNames.add(truncatedBase.toUpperCase(Locale.ROOT))) {
            return truncatedBase;
        }
        int suffix = 2;
        while (true) {
            String suffixStr = "_" + suffix++;
            String candidate = base.substring(0, Math.min(31 - suffixStr.length(), base.length())) + suffixStr;
            if (usedNames.add(candidate.toUpperCase(Locale.ROOT))) {
                return candidate;
            }
        }
    }

    List<StudentRegistration> deduplicateByMssv(List<StudentRegistration> registrations) {
        Map<String, StudentRegistration> unique = new LinkedHashMap<>();
        int anonCounter = 0;
        for (StudentRegistration reg : registrations) {
            if (reg == null) {
                continue;
            }
            String key = (reg.getMssv() != null && !reg.getMssv().isBlank())
                    ? reg.getMssv().trim().toUpperCase(Locale.ROOT)
                    : "__ANON__" + (++anonCounter);
            unique.putIfAbsent(key, reg);
        }
        return new ArrayList<>(unique.values());
    }

    List<StudentRegistration> sortVietnameseAZ(List<StudentRegistration> registrations) {
        Collator viCollator = VietnameseCandidateOrdering.newVietnameseCollator();

        List<StudentRegistration> sorted = new ArrayList<>(registrations);
        sorted.sort((a, b) -> {
            int byName = VietnameseCandidateOrdering.compareNames(a.getFullName(), b.getFullName(), viCollator);
            if (byName != 0) return byName;
            return safe(a.getMssv()).compareToIgnoreCase(safe(b.getMssv()));
        });
        return sorted;
    }

    private void addPdfCell(PdfPTable table, String text, Font font, int alignment, Color bg) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setBackgroundColor(bg);
        cell.setPadding(5);
        cell.setMinimumHeight(20);
        table.addCell(cell);
    }

    private void addSignatureCell(PdfPTable table, String label, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(label, font));
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        cell.setPaddingTop(8);
        table.addCell(cell);
    }

    private void applyThinBorders(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
    }

    private void setCell(Row row, int idx, String value, CellStyle style) {
        Cell cell = row.createCell(idx);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private String buildSubjectDisplay(String code, String name) {
        if (!code.isEmpty() && !name.isEmpty()) {
            return code + " - " + name;
        }
        return !name.isEmpty() ? name : code;
    }

    static String formatTimeSlot(int slot, int durationMinutes) {
        return ExamSlotTimeResolver.formatTimeSlot(slot, durationMinutes, Map.of());
    }

    static String formatTimeSlot(int slot, int durationMinutes, Map<Integer, ExamSlotConfig> slotConfigs) {
        return ExamSlotTimeResolver.formatTimeSlot(slot, durationMinutes, slotConfigs);
    }

    private String sanitizeSheetName(String raw, int maxLength) {
        String cleaned = safe(raw).replaceAll("[\\\\/?*\\[\\]:]", "_");
        if (cleaned.isEmpty()) {
            return "PhongThi";
        }
        return cleaned.substring(0, Math.min(maxLength, cleaned.length()));
    }

    private String safe(String value) {
        return value != null ? value.trim() : "";
    }
}
