package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.common.util.VietnamesePdfFontHelper;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import java.util.Objects;
import com.ess.modules.schedule.dto.MasterScheduleExportFilter;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ScheduleExportServiceImpl implements ScheduleExportService {

    private static final Set<String> EXPORTABLE_STATUSES = Set.of("APPROVED", "PUBLISHED");
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String UNASSIGNED_PROCTOR = "Chưa phân công";
    private static final String[] HEADERS = {
            "STT", "Mã môn", "Tên môn", "Khoa / Bộ môn",
            "Ngày thi", "Ca thi", "Phòng thi", "Giám thị 1", "Giám thị 2"
    };

    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;

    private ExamTimeframeConfigRepository examTimeframeConfigRepository;

    @Autowired(required = false)
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }

    private record MasterScheduleRow(
            int stt,
            String subjectCode,
            String subjectName,
            String faculty,
            String examDate,
            String timeSlotLabel,
            String roomCode,
            String invigilator1,
            String invigilator2
    ) {
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMasterScheduleExcel(Long scheduleId, MasterScheduleExportFilter filter) {
        ExamSchedule schedule = loadApprovedSchedule(scheduleId);
        List<MasterScheduleRow> rows = prepareFilteredRows(schedule, filter);
        return buildExcel(schedule, filter, rows);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMasterSchedulePdf(Long scheduleId, MasterScheduleExportFilter filter) {
        ExamSchedule schedule = loadApprovedSchedule(scheduleId);
        List<MasterScheduleRow> rows = prepareFilteredRows(schedule, filter);
        return buildPdf(schedule, filter, rows);
    }

    private ExamSchedule loadApprovedSchedule(Long scheduleId) {
        ExamSchedule schedule = examScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + scheduleId));

        String status = schedule.getStatus() != null ? schedule.getStatus().trim().toUpperCase(Locale.ROOT) : "";
        if (!EXPORTABLE_STATUSES.contains(status)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Chỉ cho phép xuất lịch thi chính thức khi phương án đã được phê duyệt (APPROVED hoặc PUBLISHED). Trạng thái hiện tại: "
                            + (status.isEmpty() ? "CHƯA XÁC ĐỊNH" : status));
        }
        // Never export an unsupported policy as if it required only one MCQ proctor.
        ExamStaffingPolicy.mcqProctorsForSchedule(schedule);
        return schedule;
    }

    private List<MasterScheduleRow> prepareFilteredRows(ExamSchedule schedule, MasterScheduleExportFilter filter) {
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(schedule.getId());
        Map<Integer, ExamSlotConfig> slotConfigs =
                ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule);
        MasterScheduleExportFilter effectiveFilter = filter != null ? filter : new MasterScheduleExportFilter();

        Long departmentId = numericDepartmentId(effectiveFilter.getDepartment());
        List<ExamSession> filtered = sessions.stream()
                .filter(session -> matchesFilter(session, effectiveFilter, departmentId))
                .sorted(Comparator
                        .comparing(ExamSession::getExamDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(ExamSession::getTimeSlot)
                        .thenComparing(s -> s.getRoom() != null ? safe(s.getRoom().getRoomCode()) : "", String::compareToIgnoreCase)
                        .thenComparing(s -> s.getSubject() != null ? safe(s.getSubject().getSubjectCode()) : "", String::compareToIgnoreCase))
                .toList();

        List<MasterScheduleRow> rows = new ArrayList<>(filtered.size());
        int stt = 1;
        for (ExamSession session : filtered) {
            Subject subject = session.getSubject();
            List<Invigilator> invigilators = session.getInvigilators() != null ? session.getInvigilators() : List.of();

            rows.add(new MasterScheduleRow(
                    stt++,
                    subject != null ? safe(subject.getSubjectCode()) : "",
                    subject != null ? safe(subject.getSubjectName()) : "",
                    facultyDepartmentLabel(session),
                    session.getExamDate() != null ? session.getExamDate().format(DATE_FORMATTER) : "",
                    RollCallDocumentBuilder.formatTimeSlot(session.getTimeSlot(), session.getDurationMinutes(), slotConfigs),
                    session.getRoom() != null ? safe(session.getRoom().getRoomCode()) : "",
                    formatInvigilator(invigilators, 0),
                    invigilators.size() == 1 && ExamStaffingPolicy.requiredForSchedule(subject, schedule) == 1
                            ? "Không yêu cầu" : formatInvigilator(invigilators, 1)
            ));
        }
        return rows;
    }

    private boolean matchesFilter(ExamSession session, MasterScheduleExportFilter filter, Long departmentId) {
        if (session == null) {
            return false;
        }
        Subject subject = session.getSubject();
        String faculty = subject != null ? safe(subject.getFaculty()).toLowerCase(Locale.ROOT) : "";

        if (hasText(filter.getFaculty())
                && !faculty.contains(filter.getFaculty().trim().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (departmentId != null) {
            // V2 TH/VD must retain the established subject department snapshot; do not
            // reinterpret historical schedules using a subsequently edited subject.
            Long actual = departmentForExport(session);
            if (!Objects.equals(departmentId, actual)) return false;
        } else if (hasText(filter.getDepartment())
                && !faculty.contains(filter.getDepartment().trim().toLowerCase(Locale.ROOT))) {
            // Preserve the old textual API alias used by existing non-MVC callers.
            // MVC exposes an explicit numeric ID rather than this faculty-text alias.
            return false;
        }
        if (filter.getExamDate() != null && !filter.getExamDate().equals(session.getExamDate())) {
            return false;
        }
        if (filter.getTimeSlot() != null && filter.getTimeSlot() != session.getTimeSlot()) {
            return false;
        }
        if (hasText(filter.getSubjectKeyword())) {
            String keyword = filter.getSubjectKeyword().trim().toLowerCase(Locale.ROOT);
            String code = subject != null ? safe(subject.getSubjectCode()).toLowerCase(Locale.ROOT) : "";
            String name = subject != null ? safe(subject.getSubjectName()).toLowerCase(Locale.ROOT) : "";
            return code.contains(keyword) || name.contains(keyword);
        }
        return true;
    }

    private Long departmentForExport(ExamSession session) {
        Subject subject = session.getSubject();
        boolean v2 = session.getExamSchedule() != null && session.getExamSchedule().getPolicyVersion() >= 2;
        if (v2 && (session.getResponsibleDepartmentIdSnapshot() != null || SubjectPolicy.isPracticalOrOral(subject))) {
            return session.getResponsibleDepartmentIdSnapshot();
        }
        return subject != null ? subject.getResponsibleDepartmentId() : null;
    }

    private String facultyDepartmentLabel(ExamSession session) {
        String faculty = session.getSubject() != null ? safe(session.getSubject().getFaculty()) : "";
        Long department = departmentForExport(session);
        return department == null ? faculty : faculty + " / BM #" + department;
    }

    private Long numericDepartmentId(String value) {
        if (!hasText(value)) return null;
        String text = value.trim();
        if (!text.matches("[+-]?[0-9]+")) return null;
        try {
            long id = Long.parseLong(text);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // Numeric but outside signed BIGINT: never silently treat it as faculty text.
        }
        throw new BusinessException(HttpStatus.BAD_REQUEST.value(), "ID bộ môn phải là số nguyên dương trong phạm vi BIGINT.");
    }

    private byte[] buildExcel(ExamSchedule schedule, MasterScheduleExportFilter filter, List<MasterScheduleRow> rows) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("LichThiTongThe");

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

            Row titleRow = sheet.createRow(0);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue("LỊCH THI TỔNG THỂ - " + safe(schedule.getAcademicTerm()));
            titleCell.setCellStyle(titleStyle);
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, HEADERS.length - 1));

            Row metaRow = sheet.createRow(1);
            metaRow.createCell(0).setCellValue("Trạng thái: " + safe(schedule.getStatus())
                    + " | Phạm vi: " + describeFilterScope(filter)
                    + " | Tổng số ca thi: " + rows.size());
            sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, HEADERS.length - 1));

            Row headerRow = sheet.createRow(3);
            headerRow.setHeightInPoints(24);
            for (int i = 0; i < HEADERS.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(HEADERS[i]);
                cell.setCellStyle(headerStyle);
            }

            int rowIdx = 4;
            for (MasterScheduleRow item : rows) {
                Row row = sheet.createRow(rowIdx++);
                row.setHeightInPoints(22);

                setCell(row, 0, String.valueOf(item.stt()), centerStyle);
                setCell(row, 1, item.subjectCode(), centerStyle);
                setCell(row, 2, item.subjectName(), dataStyle);
                setCell(row, 3, item.faculty(), dataStyle);
                setCell(row, 4, item.examDate(), centerStyle);
                setCell(row, 5, item.timeSlotLabel(), centerStyle);
                setCell(row, 6, item.roomCode(), centerStyle);
                setCell(row, 7, item.invigilator1(), dataStyle);
                setCell(row, 8, item.invigilator2(), dataStyle);
            }

            int[] widths = {6, 14, 30, 24, 14, 20, 12, 26, 26};
            for (int i = 0; i < widths.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể tạo file Excel lịch thi tổng thể: " + e.getMessage());
        }
    }

    private byte[] buildPdf(ExamSchedule schedule, MasterScheduleExportFilter filter, List<MasterScheduleRow> rows) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 24, 24, 28, 28);
            PdfWriter.getInstance(document, out);
            document.open();

            Font schoolFont = VietnamesePdfFontHelper.bold(11);
            Font titleFont = VietnamesePdfFontHelper.bold(14);
            Font metaFont = VietnamesePdfFontHelper.regular(10);
            Font tableHeaderFont = VietnamesePdfFontHelper.bold(9, Color.WHITE);
            Font cellFont = VietnamesePdfFontHelper.regular(8.5f);

            Paragraph school = new Paragraph("TRƯỜNG ĐẠI HỌC QUY NHƠN — PHÒNG KHẢO THÍ & ĐẢM BẢO CHẤT LƯỢNG", schoolFont);
            school.setAlignment(Element.ALIGN_CENTER);
            document.add(school);

            Paragraph title = new Paragraph("LỊCH THI TỔNG THỂ — " + safe(schedule.getAcademicTerm()), titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingBefore(4);
            title.setSpacingAfter(8);
            document.add(title);

            Paragraph meta = new Paragraph(
                    "Trạng thái: " + safe(schedule.getStatus())
                            + "    |    Phạm vi: " + describeFilterScope(filter)
                            + "    |    Tổng số ca thi: " + rows.size(),
                    metaFont
            );
            meta.setSpacingAfter(10);
            document.add(meta);

            if (rows.isEmpty()) {
                Paragraph emptyNote = new Paragraph("Không có ca thi nào phù hợp với điều kiện lọc đã chọn.", metaFont);
                emptyNote.setSpacingBefore(12);
                document.add(emptyNote);
            } else {
                PdfPTable table = new PdfPTable(HEADERS.length);
                table.setWidthPercentage(100);
                table.setWidths(new float[]{4.5f, 9f, 18f, 14f, 9f, 11.5f, 7f, 13.5f, 13.5f});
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
                for (int i = 0; i < rows.size(); i++) {
                    MasterScheduleRow item = rows.get(i);
                    Color rowBg = (i % 2 == 1) ? zebraBg : Color.WHITE;
                    addPdfCell(table, String.valueOf(item.stt()), cellFont, Element.ALIGN_CENTER, rowBg);
                    addPdfCell(table, item.subjectCode(), cellFont, Element.ALIGN_CENTER, rowBg);
                    addPdfCell(table, item.subjectName(), cellFont, Element.ALIGN_LEFT, rowBg);
                    addPdfCell(table, item.faculty(), cellFont, Element.ALIGN_LEFT, rowBg);
                    addPdfCell(table, item.examDate(), cellFont, Element.ALIGN_CENTER, rowBg);
                    addPdfCell(table, item.timeSlotLabel(), cellFont, Element.ALIGN_CENTER, rowBg);
                    addPdfCell(table, item.roomCode(), cellFont, Element.ALIGN_CENTER, rowBg);
                    addPdfCell(table, item.invigilator1(), cellFont, Element.ALIGN_LEFT, rowBg);
                    addPdfCell(table, item.invigilator2(), cellFont, Element.ALIGN_LEFT, rowBg);
                }
                document.add(table);
            }

            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("Không thể tạo file PDF lịch thi tổng thể: " + e.getMessage());
        }
    }

    private String formatInvigilator(List<Invigilator> invigilators, int index) {
        if (invigilators == null || index >= invigilators.size() || invigilators.get(index) == null) {
            return UNASSIGNED_PROCTOR;
        }
        Invigilator inv = invigilators.get(index);
        String name = safe(inv.getFullName());
        String code = safe(inv.getTeacherCode());
        if (name.isEmpty() && code.isEmpty()) {
            return UNASSIGNED_PROCTOR;
        }
        return code.isEmpty() ? name : name + " (" + code + ")";
    }

    private String describeFilterScope(MasterScheduleExportFilter filter) {
        if (filter == null) {
            return "Toàn trường";
        }
        List<String> parts = new ArrayList<>();
        if (hasText(filter.getFaculty())) {
            parts.add("Khoa: " + filter.getFaculty().trim());
        }
        if (hasText(filter.getDepartment())) {
            parts.add("Bộ môn: " + filter.getDepartment().trim());
        }
        if (filter.getExamDate() != null) {
            parts.add("Ngày: " + filter.getExamDate().format(DATE_FORMATTER));
        }
        if (filter.getTimeSlot() != null) {
            parts.add("Ca: " + filter.getTimeSlot());
        }
        if (hasText(filter.getSubjectKeyword())) {
            parts.add("Môn: " + filter.getSubjectKeyword().trim());
        }
        return parts.isEmpty() ? "Toàn trường" : String.join(", ", parts);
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

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String safe(String value) {
        return value != null ? value.trim() : "";
    }
}
