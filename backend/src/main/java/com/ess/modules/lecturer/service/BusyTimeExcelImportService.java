package com.ess.modules.lecturer.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.exception.BusinessException;
import com.ess.common.util.StrictExcelHelper;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.dto.WorkbookValidation;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/** FR-03 bulk busy declarations: same current exam-calendar policy as the individual form. */
@Service
@RequiredArgsConstructor
public class BusyTimeExcelImportService {
    public static final String COL_TEACHER_CODE = "Mã GV";
    public static final String COL_DATE = "Ngày bận";
    public static final String COL_SLOT = "Ca";
    public static final String COL_REASON = "Lý do";
    public static final List<String> REQUIRED_HEADERS = List.of(COL_TEACHER_CODE, COL_DATE, COL_SLOT);

    private final InvigilatorRepository invigilators;
    private final LecturerBusyTimeRepository busyTimes;
    private final ExamTimeframeConfigRepository timeframes;
    @Autowired @Lazy
    private ScheduleTimeBlockService schedulingPolicyGate;

    private record BusyKey(Long teacherId, LocalDate date, int slot) {}
    private record Candidate(BusyKey key, String reason) {
        LecturerBusyTime entity() {
            return LecturerBusyTime.builder().teacherId(key.teacherId()).busyDate(key.date())
                    .busySlot(key.slot()).reason(reason).build();
        }
    }
    private record ImportPlan(WorkbookValidation validation, List<Candidate> rows) {
        ImportPlan { rows = List.copyOf(rows); }
    }

    public byte[] generateTemplate() {
        var headers = new ArrayList<>(REQUIRED_HEADERS);
        headers.add(COL_REASON);
        return StrictExcelHelper.buildTemplateBytes("LichBan", headers,
                List.of("GV101", "2030-01-15", "2", "Họp khoa"));
    }

    @Transactional(readOnly = true)
    public WorkbookValidation previewBusyTimesExcel(MultipartFile file) {
        return validateWorkbook(file).validation();
    }

    @Transactional(rollbackFor = Exception.class)
    public ExcelImportResultDTO importBusyTimesFromExcel(MultipartFile file) {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
        var plan = validateWorkbook(file); // revalidate fresh DB under the same gate used by individual busy/timeframe changes
        var validation = plan.validation();
        if (!validation.clean()) {
            return ExcelImportResultDTO.builder().totalRows(validation.totalRows())
                    .importedRows(0).failedRows(validation.failedRows()).errors(validation.errors()).build();
        }
        var saved = busyTimes.saveAllAndFlush(plan.rows().stream().map(Candidate::entity).toList());
        return ExcelImportResultDTO.builder().totalRows(validation.totalRows()).importedRows(saved.size())
                .failedRows(0).errors(List.of()).build();
    }

    private ImportPlan validateWorkbook(MultipartFile file) {
        StrictExcelHelper.validateExcelFile(file);
        var calendar = timeframes.findTopByOrderByIdDesc().orElse(null);
        Map<String, List<Long>> teacherIds = new HashMap<>();
        for (Invigilator teacher : invigilators.findAll()) {
            if (teacher.getTeacherCode() != null && teacher.getId() != null) {
                teacherIds.computeIfAbsent(normalize(teacher.getTeacherCode()), ignored -> new ArrayList<>())
                        .add(teacher.getId());
            }
        }
        Set<BusyKey> existing = new HashSet<>();
        if (calendar != null && calendar.getStartDate() != null && calendar.getEndDate() != null
                && !calendar.getEndDate().isBefore(calendar.getStartDate())) {
            for (LecturerBusyTime row : busyTimes.findByBusyDateBetween(calendar.getStartDate(), calendar.getEndDate())) {
                existing.add(new BusyKey(row.getTeacherId(), row.getBusyDate(), row.getBusySlot()));
            }
        }

        Set<BusyKey> inWorkbook = new HashSet<>();
        List<ErrorDetail> errors = new ArrayList<>();
        List<Candidate> candidates = new ArrayList<>();
        Map<String, Integer> columns = new LinkedHashMap<>();
        int totalRows = 0;

        try (Workbook book = WorkbookFactory.create(file.getInputStream())) {
            if (book.getNumberOfSheets() == 0) throw new BusinessException("File Excel không có dữ liệu");
            Sheet sheet = book.getSheetAt(0);
            var header = StrictExcelHelper.validateStrictHeaders(sheet.getRow(0), REQUIRED_HEADERS, List.of(COL_REASON));
            columns.put("teacherCode", header.get(COL_TEACHER_CODE));
            columns.put("busyDate", header.get(COL_DATE));
            columns.put("busySlot", header.get(COL_SLOT));
            if (header.containsKey(COL_REASON)) columns.put("reason", header.get(COL_REASON));
            for (int index = 1; index <= sheet.getLastRowNum(); index++) {
                Row row = sheet.getRow(index);
                if (StrictExcelHelper.isRowBlank(row, header)) continue;
                int excelRow = index + 1;
                StrictExcelHelper.assertNoExtraDataCells(row, header, excelRow);
                totalRows++;
                int before = errors.size();
                String code = StrictExcelHelper.getCellString(row, header.get(COL_TEACHER_CODE));
                var matches = teacherIds.getOrDefault(normalize(code), List.of());
                Long teacherId = matches.size() == 1 ? matches.getFirst() : null;
                if (teacherId == null) {
                    addError(errors, excelRow, "teacherCode", code,
                            code.isBlank() ? "Mã giảng viên không được để trống"
                                    : "Mã giảng viên không tồn tại hoặc không xác định duy nhất.");
                }
                String displayDate = StrictExcelHelper.getCellString(row, header.get(COL_DATE));
                LocalDate date = readDate(row, header.get(COL_DATE));
                if (date == null) {
                    addError(errors, excelRow, "busyDate", displayDate, "Ngày bận phải là ngày hợp lệ (YYYY-MM-DD hoặc ô ngày Excel).");
                } else {
                    try { LecturerService.requireConfiguredBusyDate(date, calendar); }
                    catch (BusinessException error) { addError(errors, excelRow, "busyDate", displayDate, error.getMessage()); }
                }
                String displaySlot = StrictExcelHelper.getCellString(row, header.get(COL_SLOT));
                Integer slot = readSlot(row, header.get(COL_SLOT));
                if (slot == null) {
                    addError(errors, excelRow, "busySlot", displaySlot, "Ca bận phải là số nguyên từ 1 đến 4.");
                } else if (calendar != null && calendar.getStartDate() != null && calendar.getEndDate() != null) {
                    try { LecturerService.requireConfiguredBusySlot(slot, calendar); }
                    catch (BusinessException error) { addError(errors, excelRow, "busySlot", displaySlot, error.getMessage()); }
                }
                String reason = header.containsKey(COL_REASON)
                        ? StrictExcelHelper.getCellString(row, header.get(COL_REASON)) : "";
                if (reason.length() > 255) {
                    addError(errors, excelRow, "reason", reason, "Lý do ca bận không được vượt quá 255 ký tự.");
                }

                if (teacherId != null && date != null && slot != null) {
                    var key = new BusyKey(teacherId, date, slot);
                    if (existing.contains(key)) {
                        addError(errors, excelRow, "busySlot", displaySlot, "Giảng viên đã đăng ký ca bận này.");
                    } else if (!inWorkbook.add(key)) {
                        addError(errors, excelRow, "busySlot", displaySlot, "Ca bận bị trùng trong file Excel.");
                    }
                    if (errors.size() == before) {
                        candidates.add(new Candidate(key, reason.isEmpty() ? null : reason));
                    }
                }
            }
        } catch (BusinessException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new BusinessException("Không thể đọc file Excel. Vui lòng kiểm tra định dạng tệp.");
        }
        if (totalRows == 0) throw new BusinessException("File Excel không chứa dòng dữ liệu nào");
        return new ImportPlan(WorkbookValidation.from(totalRows, columns, errors), candidates);
    }

    private static String normalize(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }
    private static LocalDate readDate(Row row, int column) {
        Cell cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.STRING) {
                return LocalDate.parse(cell.getStringCellValue().trim());
            }
            if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)
                    && DateUtil.isValidExcelDate(cell.getNumericCellValue())) {
                var dateTime = cell.getLocalDateTimeCellValue();
                return dateTime != null && LocalTime.MIDNIGHT.equals(dateTime.toLocalTime()) ? dateTime.toLocalDate() : null;
            }
        } catch (DateTimeParseException | IllegalArgumentException error) {
            return null;
        }
        return null;
    }
    private static Integer readSlot(Row row, int column) {
        Cell cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        if (cell.getCellType() == CellType.STRING) {
            String value = cell.getStringCellValue().trim();
            if (value.matches("[1-4]")) return Integer.valueOf(value);
        } else if (cell.getCellType() == CellType.NUMERIC) {
            double value = cell.getNumericCellValue();
            if (value == Math.floor(value) && value >= LecturerService.MIN_BUSY_SLOT && value <= LecturerService.MAX_BUSY_SLOT)
                return (int) value;
        }
        return null;
    }

    private static void addError(List<ErrorDetail> errors, int row, String field, String value, String reason) {
        errors.add(ErrorDetail.builder().row(row).field(field).rejectedValue(value).reason(reason).build());
    }
}
