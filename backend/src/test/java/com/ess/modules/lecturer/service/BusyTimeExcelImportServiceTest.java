package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BusyTimeExcelImportServiceTest {
    private static final LocalDate START = LocalDate.of(2030, 1, 1);
    private static final LocalDate END = LocalDate.of(2030, 1, 31);
    private static final LocalDate DAY = LocalDate.of(2030, 1, 15);
    @Mock InvigilatorRepository teachers;
    @Mock LecturerBusyTimeRepository busyTimes;
    @Mock ExamTimeframeConfigRepository timeframes;
    @Mock ScheduleTimeBlockService gate;
    @InjectMocks BusyTimeExcelImportService service;

    @BeforeEach void wireGate() {
        ReflectionTestUtils.setField(service, "schedulingPolicyGate", gate);
    }

    private void calendarAndTeachers() {
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(START).endDate(END).excludedDates(Set.of(DAY.plusDays(1)))
                .slots(List.of(slot(1, true), slot(2, true), slot(3, true), slot(4, false))).build()));
        when(teachers.findAll()).thenReturn(List.of(
                Invigilator.builder().id(11L).teacherCode("GV101").build(),
                Invigilator.builder().id(12L).teacherCode("GV102").build()));
    }

    private static ExamSlotConfig slot(int number, boolean enabled) {
        return ExamSlotConfig.builder().slotNumber(number).enabled(enabled).build();
    }
    private static List<String> headers() {
        var h = new ArrayList<>(BusyTimeExcelImportService.REQUIRED_HEADERS);
        h.add(BusyTimeExcelImportService.COL_REASON);
        return h;
    }
    private MockMultipartFile workbook(List<String> headers, List<List<String>> rows) throws IOException {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("LichBan");
            var header = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) header.createCell(i).setCellValue(headers.get(i));
            for (int r = 0; r < rows.size(); r++) {
                var row = sheet.createRow(r + 1);
                for (int i = 0; i < rows.get(r).size(); i++) row.createCell(i).setCellValue(rows.get(r).get(i));
            }
            book.write(out);
            return file(out.toByteArray());
        }
    }
    private static MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "busy.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
    }

    @Test void templateContainsApprovedRequiredColumnsAndOptionalReason() throws IOException {
        try (var book = WorkbookFactory.create(new ByteArrayInputStream(service.generateTemplate()))) {
            var header = book.getSheetAt(0).getRow(0);
            assertThat(header.getLastCellNum()).isEqualTo((short)4);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Mã GV");
            assertThat(header.getCell(1).getStringCellValue()).isEqualTo("Ngày bận");
            assertThat(header.getCell(2).getStringCellValue()).isEqualTo("Ca");
            assertThat(header.getCell(3).getStringCellValue()).isEqualTo("Lý do");
        }
    }

    @Test void cleanPreviewNeverWritesAndOptionalReasonMayBeOmitted() throws IOException {
        calendarAndTeachers();
        var file = workbook(BusyTimeExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("gv101", "2030-01-15", "2"), List.of("GV102", "2030-01-15", "2")));
        var result = service.previewBusyTimesExcel(file);
        assertThat(result.clean()).isTrue();
        assertThat(result.totalRows()).isEqualTo(2);
        assertThat(result.columns()).containsEntry("teacherCode", 0)
                .containsEntry("busyDate", 1).containsEntry("busySlot", 2).doesNotContainKey("reason");
        verifyNoInteractions(gate);
        verify(busyTimes, never()).save(any());
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void previewDetectsMissingTeacherBadDateDisabledSlotAndDuplicatesWithoutWrites() throws IOException {
        calendarAndTeachers();
        when(busyTimes.findByBusyDateBetween(START, END)).thenReturn(List.of(
                LecturerBusyTime.builder().teacherId(11L).busyDate(DAY).busySlot(1).build()));
        var file = workbook(headers(), List.of(
                List.of("GV101", "2030-01-15", "2", "Họp khoa"),
                List.of("gv101", "2030-01-15", "2", ""),
                List.of("GV999", "2030-01-15", "2", ""),
                List.of("GV102", "2030-02-30", "5", ""),
                List.of("GV102", "2030-01-16", "4", ""),
                List.of("GV101", "2030-01-15", "1", ""),
                List.of("GV102", "2029-12-31", "1", "a".repeat(256))));
        var result = service.previewBusyTimesExcel(file);
        assertThat(result.totalRows()).isEqualTo(7);
        assertThat(result.failedRows()).isEqualTo(6);
        assertThat(result.issues()).anyMatch(i -> i.row() == 3 && i.field().equals("busySlot") && i.reason().contains("trùng"))
                .anyMatch(i -> i.row() == 4 && i.field().equals("teacherCode"))
                .anyMatch(i -> i.row() == 5 && i.field().equals("busyDate"))
                .anyMatch(i -> i.row() == 5 && i.field().equals("busySlot"))
                .anyMatch(i -> i.row() == 6 && i.field().equals("busyDate") && i.reason().contains("ngày nghỉ"))
                .anyMatch(i -> i.row() == 6 && i.field().equals("busySlot") && i.reason().contains("không được bật"))
                .anyMatch(i -> i.row() == 7 && i.field().equals("busySlot") && i.reason().contains("đã đăng ký"))
                .anyMatch(i -> i.row() == 8 && i.field().equals("busyDate"))
                .anyMatch(i -> i.row() == 8 && i.field().equals("reason"));
        verifyNoInteractions(gate);
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void cleanApplyPersistsAllRowsInOneBatchUnderGate() throws IOException {
        calendarAndTeachers();
        when(busyTimes.saveAllAndFlush(anyList())).thenAnswer(call -> call.getArgument(0));
        var file = workbook(headers(), List.of(
                List.of(" gv101 ", "2030-01-15", "2", "Họp khoa"),
                List.of("GV102", "2030-01-15", "3", "")));
        var result = service.importBusyTimesFromExcel(file);
        assertThat(result.getImportedRows()).isEqualTo(2);
        assertThat(result.getFailedRows()).isZero();
        var order = inOrder(gate, timeframes, busyTimes);
        order.verify(gate).lockForMutation();
        order.verify(timeframes).findTopByOrderByIdDesc();
        order.verify(busyTimes).findByBusyDateBetween(START, END);
        order.verify(busyTimes).saveAllAndFlush(argThat(rows -> {
            var saved = new ArrayList<LecturerBusyTime>();
            rows.forEach(saved::add);
            return saved.size() == 2 && saved.get(0).getTeacherId().equals(11L)
                    && saved.get(0).getBusyDate().equals(DAY) && saved.get(0).getBusySlot() == 2
                    && "Họp khoa".equals(saved.get(0).getReason())
                    && saved.get(1).getTeacherId().equals(12L) && saved.get(1).getBusySlot() == 3
                    && saved.get(1).getReason() == null;
        }));
    }

    @Test void oneInvalidRowRejectsAllBeforeSave() throws IOException {
        calendarAndTeachers();
        var file = workbook(headers(), List.of(
                List.of("GV101", "2030-01-15", "2", ""),
                List.of("GV999", "2030-01-15", "3", "")));
        var result = service.importBusyTimesFromExcel(file);
        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getFailedRows()).isEqualTo(1);
        assertThat(result.getImportedRows()).isZero();
        verify(gate).lockForMutation();
        verify(busyTimes, never()).save(any());
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void staleCleanPreviewCannotCommitAfterConcurrentBusyDeclaration() throws IOException {
        calendarAndTeachers();
        when(busyTimes.findByBusyDateBetween(START, END)).thenReturn(List.of(), List.of(
                LecturerBusyTime.builder().teacherId(11L).busyDate(DAY).busySlot(2).build()));
        var file = workbook(headers(), List.of(List.of("GV101", "2030-01-15", "2", "")));
        assertThat(service.previewBusyTimesExcel(file).clean()).isTrue();
        var apply = service.importBusyTimesFromExcel(file);
        assertThat(apply.getImportedRows()).isZero();
        assertThat(apply.getFailedRows()).isEqualTo(1);
        verify(gate).lockForMutation();
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void stalePreviewRevalidatesCalendarIfOfficerDisablesSlot() throws IOException {
        when(teachers.findAll()).thenReturn(List.of(Invigilator.builder().id(11L).teacherCode("GV101").build()));
        var initial = ExamTimeframeConfig.builder().startDate(START).endDate(END).slots(List.of(slot(2, true))).build();
        var changed = ExamTimeframeConfig.builder().startDate(START).endDate(END).slots(List.of(slot(2, false))).build();
        when(timeframes.findTopByOrderByIdDesc()).thenReturn(Optional.of(initial), Optional.of(changed));
        var file = workbook(headers(), List.of(List.of("GV101", "2030-01-15", "2", "")));
        assertThat(service.previewBusyTimesExcel(file).clean()).isTrue();
        var apply = service.importBusyTimesFromExcel(file);
        assertThat(apply.getImportedRows()).isZero();
        assertThat(apply.getFailedRows()).isEqualTo(1);
        verify(gate).lockForMutation();
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void dateCellsAreRealDatesAndRoundedSlotsAreNotAccepted() throws IOException {
        calendarAndTeachers();
        byte[] bytes;
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("LichBan");
            var header = sheet.createRow(0);
            for (int i = 0; i < headers().size(); i++) header.createCell(i).setCellValue(headers().get(i));
            var dateStyle = book.createCellStyle();
            dateStyle.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd"));
            var roundedStyle = book.createCellStyle();
            roundedStyle.setDataFormat(book.createDataFormat().getFormat("0"));
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("GV101");
            var date = row.createCell(1); date.setCellValue(DAY.atStartOfDay()); date.setCellStyle(dateStyle);
            row.createCell(2).setCellValue(2d);
            var bad = sheet.createRow(2);
            bad.createCell(0).setCellValue("GV102");
            var date2 = bad.createCell(1); date2.setCellValue(DAY.atTime(12, 0)); date2.setCellStyle(dateStyle);
            var slot = bad.createCell(2); slot.setCellValue(1.6d); slot.setCellStyle(roundedStyle);
            book.write(out); bytes = out.toByteArray();
        }
        var preview = service.previewBusyTimesExcel(file(bytes));
        assertThat(preview.totalRows()).isEqualTo(2);
        assertThat(preview.failedRows()).isEqualTo(1);
        assertThat(preview.issues()).anyMatch(i -> i.row() == 3 && i.field().equals("busyDate"))
                .anyMatch(i -> i.row() == 3 && i.field().equals("busySlot"));
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }

    @Test void invalidHeadersAreRejectedWithoutPersistence() throws IOException {
        var file = workbook(List.of("Mã GV", "Ngày bận", "Sai cột"), List.of(List.of("GV101", "2030-01-15", "2")));
        assertThatThrownBy(() -> service.previewBusyTimesExcel(file)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(gate);
        verify(busyTimes, never()).saveAllAndFlush(anyList());
    }
}
