package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.MasterScheduleExportFilter;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-50][ESS-226] ScheduleExportService Master Export Unit Tests")
class ScheduleExportServiceTest {

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @InjectMocks
    private ScheduleExportServiceImpl scheduleExportService;

    private ExamSchedule buildSchedule(String status) {
        return ExamSchedule.builder()
                .id(10L)
                .academicTerm("HK1 2026-2027")
                .status(status)
                .startDate(LocalDate.of(2026, 12, 15))
                .endDate(LocalDate.of(2026, 12, 30))
                .build();
    }

    private List<ExamSession> buildSampleSessions(ExamSchedule schedule) {
        Invigilator gv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("Nguyễn Minh Quân").build();
        Invigilator gv2 = Invigilator.builder().id(2L).teacherCode("GV002").fullName("Trần Ngọc Lan").build();
        Invigilator gv3 = Invigilator.builder().id(3L).teacherCode("GV003").fullName("Phạm Quốc Huy").build();

        ExamSession s1 = ExamSession.builder()
                .id(101L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(1)
                .durationMinutes(90)
                .room(Room.builder().id(1L).roomCode("A101").building("A").capacity(40).roomType("THEORY").build())
                .subject(Subject.builder().id(1L).subjectCode("IT3011").subjectName("Cấu trúc dữ liệu").faculty("Công nghệ Thông tin").build())
                .invigilators(new ArrayList<>(List.of(gv1, gv2)))
                .build();

        ExamSession s2 = ExamSession.builder()
                .id(102L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 17))
                .timeSlot(2)
                .durationMinutes(90)
                .room(Room.builder().id(2L).roomCode("B202").building("B").capacity(35).roomType("THEORY").build())
                .subject(Subject.builder().id(2L).subjectCode("EC2010").subjectName("Kinh tế vi mô").faculty("Kinh tế & Kế toán").build())
                .invigilators(new ArrayList<>(List.of(gv3)))
                .build();

        ExamSession s3 = ExamSession.builder()
                .id(103L)
                .examSchedule(schedule)
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(3)
                .durationMinutes(90)
                .room(Room.builder().id(3L).roomCode("A102").building("A").capacity(40).roomType("LAB").build())
                .subject(Subject.builder().id(3L).subjectCode("IT4020").subjectName("Phát triển phần mềm").faculty("Công nghệ Thông tin").build())
                .invigilators(new ArrayList<>(List.of(gv1, gv3)))
                .build();

        return List.of(s2, s3, s1);
    }

    @Test
    @DisplayName("exportMasterScheduleExcel exports all school sessions sorted chronologically when APPROVED")
    void exportMasterScheduleExcel_WhenApprovedAndNoFilter_ExportsAllSessionsChronologically() throws Exception {
        ExamSchedule schedule = buildSchedule("APPROVED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter());

        assertNotNull(excelBytes);
        assertEquals('P', (char) excelBytes[0]);
        assertEquals('K', (char) excelBytes[1]);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);

            List<String> expectedHeaders = List.of(
                    "STT", "Mã môn", "Tên môn", "Khoa / Bộ môn",
                    "Ngày thi", "Ca thi", "Phòng thi", "Giám thị 1", "Giám thị 2"
            );
            List<String> actualHeaders = new ArrayList<>();
            for (int i = 0; i < expectedHeaders.size(); i++) {
                actualHeaders.add(header.getCell(i).getStringCellValue());
            }
            assertEquals(expectedHeaders, actualHeaders);

            int start = header.getRowNum() + 1;
            assertEquals("IT3011", sheet.getRow(start).getCell(1).getStringCellValue());
            assertEquals("IT4020", sheet.getRow(start + 1).getCell(1).getStringCellValue());
            assertEquals("EC2010", sheet.getRow(start + 2).getCell(1).getStringCellValue());
            assertTrue(sheet.getRow(start).getCell(7).getStringCellValue().contains("Nguyễn Minh Quân"));
            assertTrue(sheet.getRow(start).getCell(8).getStringCellValue().contains("Trần Ngọc Lan"));
            assertEquals("Chưa phân công", sheet.getRow(start + 2).getCell(8).getStringCellValue());
        }
    }

    @Test
    @DisplayName("exportMasterSchedulePdf exports valid Vietnamese PDF when PUBLISHED")
    void exportMasterSchedulePdf_WhenPublished_ExportsValidPdfWithAllColumns() throws Exception {
        ExamSchedule schedule = buildSchedule("PUBLISHED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        byte[] pdfBytes = scheduleExportService.exportMasterSchedulePdf(10L, null);

        assertNotNull(pdfBytes);
        assertTrue(pdfBytes.length > 500);
        String text = extractPdfText(pdfBytes);
        assertTrue(text.contains("IT3011"));
        assertTrue(text.contains("Cấu trúc dữ liệu"));
        assertTrue(text.contains("Công nghệ Thông tin"));
        assertTrue(text.contains("Kinh tế vi mô"));
        assertTrue(text.contains("Nguyễn Minh Quân"));
        assertTrue(text.contains("Trần Ngọc Lan"));
    }

    @Test
    @DisplayName("exportMasterScheduleExcel filters strictly by faculty")
    void exportMasterScheduleExcel_WhenFilteredByFaculty_ReturnsOnlyMatchingFaculty() throws Exception {
        ExamSchedule schedule = buildSchedule("APPROVED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        MasterScheduleExportFilter filter = MasterScheduleExportFilter.builder()
                .faculty("công nghệ thông tin")
                .build();

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, filter);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;

            assertEquals("IT3011", sheet.getRow(start).getCell(1).getStringCellValue());
            assertEquals("IT4020", sheet.getRow(start + 1).getCell(1).getStringCellValue());
            assertNull(sheet.getRow(start + 2));
        }
    }

    @Test
    @DisplayName("exportMasterScheduleExcel filters strictly by department")
    void exportMasterScheduleExcel_WhenFilteredByDepartment_ReturnsOnlyMatchingDepartment() throws Exception {
        ExamSchedule schedule = buildSchedule("PUBLISHED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        MasterScheduleExportFilter filter = MasterScheduleExportFilter.builder()
                .department("Kế toán")
                .build();

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, filter);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;

            assertEquals("EC2010", sheet.getRow(start).getCell(1).getStringCellValue());
            assertNull(sheet.getRow(start + 1));
        }
    }

    @Test
    @DisplayName("exportMasterScheduleExcel supports combined filter by faculty, examDate, timeSlot, and subject")
    void exportMasterScheduleExcel_WhenCombinedFilter_ReturnsExactMatchingSession() throws Exception {
        ExamSchedule schedule = buildSchedule("APPROVED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        MasterScheduleExportFilter filter = MasterScheduleExportFilter.builder()
                .faculty("Công nghệ")
                .examDate(LocalDate.of(2026, 12, 16))
                .timeSlot(3)
                .subjectKeyword("phần mềm")
                .build();

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, filter);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;

            assertEquals("IT4020", sheet.getRow(start).getCell(1).getStringCellValue());
            assertEquals("A102", sheet.getRow(start).getCell(6).getStringCellValue());
            assertNull(sheet.getRow(start + 1));
        }
    }

    @Test
    @DisplayName("exportMasterScheduleExcel blocks DRAFT schedule with HTTP 400 BusinessException")
    void exportMasterScheduleExcel_WhenDraftStatus_BlocksWithHttp400() {
        ExamSchedule draft = buildSchedule("DRAFT");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(draft));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter()));

        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("APPROVED"));
    }

    @Test
    @DisplayName("exportMasterSchedulePdf blocks PENDING_APPROVAL schedule with HTTP 400 BusinessException")
    void exportMasterSchedulePdf_WhenPendingApprovalStatus_BlocksWithHttp400() {
        ExamSchedule pending = buildSchedule("PENDING_APPROVAL");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(pending));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scheduleExportService.exportMasterSchedulePdf(10L, new MasterScheduleExportFilter()));

        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().contains("PENDING_APPROVAL"));
    }

    @Test
    @DisplayName("exportMasterScheduleExcel throws ResourceNotFoundException when schedule does not exist")
    void exportMasterScheduleExcel_WhenScheduleMissing_ThrowsNotFound() {
        when(examScheduleRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> scheduleExportService.exportMasterScheduleExcel(999L, new MasterScheduleExportFilter()));
    }

    @Test
    @DisplayName("exportMasterSchedulePdf handles empty filtered result gracefully with informational notice")
    void exportMasterSchedulePdf_WhenNoSessionMatchesFilter_GeneratesValidEmptyNoticePdf() throws Exception {
        ExamSchedule schedule = buildSchedule("APPROVED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        MasterScheduleExportFilter filter = MasterScheduleExportFilter.builder()
                .faculty("Khoa Không Tồn Tại")
                .build();

        byte[] pdfBytes = scheduleExportService.exportMasterSchedulePdf(10L, filter);

        assertNotNull(pdfBytes);
        String text = extractPdfText(pdfBytes);
        assertTrue(text.contains("Không có ca thi nào phù hợp"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void exportNonGeneralMcqWithOneProctorDoesNotShowASecondAsUnassigned(int policyVersion) throws Exception {
        var schedule = buildSchedule("PUBLISHED");
        schedule.setPolicyVersion(policyVersion);
        var session = buildSampleSessions(schedule).stream().filter(exam -> exam.getId() == 101L)
                .findFirst().orElseThrow();
        session.getSubject().setGeneral(false);
        session.getSubject().setExamFormat("MULTIPLE_CHOICE");
        session.getInvigilators().removeLast();
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        byte[] excel = scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter());
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            var sheet = workbook.getSheetAt(0);
            var row = sheet.getRow(findHeaderRow(sheet).getRowNum() + 1);
            assertTrue(row.getCell(7).getStringCellValue().contains("GV001"));
            assertEquals("Không yêu cầu", row.getCell(8).getStringCellValue());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void exportMcq2ReportsActualSecondOrMissingAssignment(int assignedCount) throws Exception {
        var schedule = buildSchedule("PUBLISHED");
        schedule.setPolicyVersion(3);
        var session = buildSampleSessions(schedule).stream().filter(exam -> exam.getId() == 101L)
                .findFirst().orElseThrow();
        session.getSubject().setExamFormat("MULTIPLE_CHOICE");
        session.getInvigilators().forEach(i -> i.setDepartmentId(7L));
        if (assignedCount == 1) session.getInvigilators().removeLast();
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        byte[] excel = scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter());
        byte[] pdf = scheduleExportService.exportMasterSchedulePdf(10L, new MasterScheduleExportFilter());
        String expected = assignedCount == 1 ? "Chưa phân công" : "GV002";
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            var sheet = workbook.getSheetAt(0);
            var row = sheet.getRow(findHeaderRow(sheet).getRowNum() + 1);
            assertTrue(row.getCell(7).getStringCellValue().contains("GV001"));
            String second = row.getCell(8).getStringCellValue();
            assertTrue(second.contains(expected));
            assertNotEquals("Không yêu cầu", second);
        }
        assertTrue(extractPdfText(pdf).contains(expected));
    }

    @Test
    void unsupportedSchedulePolicyCannotSilentlyExportAsMcq1() {
        var schedule = buildSchedule("PUBLISHED");
        schedule.setPolicyVersion(99);
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        var ex = assertThrows(BusinessException.class,
                () -> scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter()));
        assertEquals(409, ex.getCode());
        org.mockito.Mockito.verifyNoInteractions(examSessionRepository);
    }

    @Test
    @DisplayName("exportMasterScheduleExcel and PDF produce 100% matching filtered subjects")
    void exportMasterScheduleExcelAndPdf_ShouldBeConsistent() throws Exception {
        ExamSchedule schedule = buildSchedule("PUBLISHED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        MasterScheduleExportFilter filter = MasterScheduleExportFilter.builder()
                .examDate(LocalDate.of(2026, 12, 16))
                .build();

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, filter);
        byte[] pdfBytes = scheduleExportService.exportMasterSchedulePdf(10L, filter);
        String pdfText = extractPdfText(pdfBytes);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;
            String code1 = sheet.getRow(start).getCell(1).getStringCellValue();
            String code2 = sheet.getRow(start + 1).getCell(1).getStringCellValue();

            assertTrue(pdfText.contains(code1));
            assertTrue(pdfText.contains(code2));
            assertFalse(pdfText.contains("EC2010"));
        }
    }

    @Test
    @DisplayName("exportMasterSchedule formats slot end time dynamically from session durationMinutes")
    void exportMasterScheduleExcelAndPdf_WhenSessionDurationVaries_FormatsActualEndTime() throws Exception {
        ExamSchedule schedule = buildSchedule("APPROVED");
        List<ExamSession> sessions = buildSampleSessions(schedule);
        sessions.get(2).setDurationMinutes(120);
        sessions.get(0).setDurationMinutes(60);

        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(sessions);

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter());
        byte[] pdfBytes = scheduleExportService.exportMasterSchedulePdf(10L, new MasterScheduleExportFilter());

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;
            assertEquals("Ca 1 (07:00-09:00)", sheet.getRow(start).getCell(5).getStringCellValue());
            assertEquals("Ca 3 (13:30-15:00)", sheet.getRow(start + 1).getCell(5).getStringCellValue());
            assertEquals("Ca 2 (09:30-10:30)", sheet.getRow(start + 2).getCell(5).getStringCellValue());
        }

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("Ca 1 (07:00-09:00)"));
        assertTrue(pdfText.contains("Ca 2 (09:30-10:30)"));
    }

    @Test
    @DisplayName("[P1] exportMasterSchedule uses ExamSlotConfig.startTime (08:00, 90m -> 08:00-09:30) in Excel and PDF")
    void exportMasterScheduleExcelAndPdf_WhenCustomSlotConfigExists_UsesConfiguredStartTime() throws Exception {
        ExamTimeframeConfigRepository timeframeRepo = mock(ExamTimeframeConfigRepository.class);
        ExamTimeframeConfig timeframe = ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 15))
                .endDate(LocalDate.of(2026, 12, 30))
                .requiredSlots(4)
                .slots(List.of(
                        ExamSlotConfig.builder()
                                .slotNumber(1)
                                .label("Ca 1")
                                .startTime(LocalTime.of(8, 0))
                                .durationMinutes(90)
                                .bufferMinutes(15)
                                .enabled(true)
                                .build()
                ))
                .build();
        when(timeframeRepo.findAll()).thenReturn(List.of(timeframe));
        scheduleExportService.setExamTimeframeConfigRepository(timeframeRepo);

        ExamSchedule schedule = buildSchedule("APPROVED");
        when(examScheduleRepository.findById(10L)).thenReturn(Optional.of(schedule));
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(buildSampleSessions(schedule));

        byte[] excelBytes = scheduleExportService.exportMasterScheduleExcel(10L, new MasterScheduleExportFilter());
        byte[] pdfBytes = scheduleExportService.exportMasterSchedulePdf(10L, new MasterScheduleExportFilter());

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            assertEquals("Ca 1 (08:00-09:30)", sheet.getRow(header.getRowNum() + 1).getCell(5).getStringCellValue());
        }

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("Ca 1 (08:00-09:30)"));
        assertFalse(pdfText.contains("07:00-08:30"));
    }

    private Row findHeaderRow(Sheet sheet) {
        for (int r = 0; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row != null && row.getCell(0) != null && "STT".equals(row.getCell(0).getStringCellValue())) {
                return row;
            }
        }
        return null;
    }

    private String extractPdfText(byte[] pdfBytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (PdfReader reader = new PdfReader(pdfBytes)) {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                sb.append(extractor.getTextFromPage(page)).append('\n');
            }
        }
        return sb.toString();
    }
}
