package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-49][ESS-222] SeatingRollCallService Attendance Export Unit Tests")
class SeatingRollCallExportTest {

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private StudentRegistrationRepository studentRegistrationRepository;

    @InjectMocks
    private SeatingRollCallService seatingRollCallService;

    @Mock
    private ExamScheduleRepository schedules;

    @BeforeEach
    void configureEditableScheduleUnderLock() {
        seatingRollCallService.setExamScheduleRepository(schedules);
        lenient().when(examSessionRepository.findScheduleIdBySessionId(100L)).thenReturn(Optional.of(10L));
        lenient().when(schedules.lockAndFetchScheduleState(10L)).thenReturn(
                java.util.Collections.singletonList(new Object[]{"DRAFT", false}));
    }

    private ExamSession buildSampleSession() {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(10L)
                .academicTerm("HK1 2026-2027")
                .status("DRAFT")
                .build();
        Room room = Room.builder()
                .id(1L)
                .roomCode("A101")
                .building("A")
                .capacity(40)
                .roomType("THEORY")
                .build();
        Subject subject = Subject.builder()
                .id(5L)
                .subjectCode("1050273")
                .subjectName("Triết học Mác - Lênin")
                .faculty("Khoa Lý luận chính trị")
                .build();

        ExamSession session = ExamSession.builder()
                .id(100L)
                .examSchedule(schedule)
                .room(room)
                .subject(subject)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .durationMinutes(90)
                .registrations(new ArrayList<>())
                .build();

        session.getRegistrations().add(StudentRegistration.builder()
                .id(1L)
                .mssv("4651050002")
                .fullName("Trần Thị Bình")
                .classGroup("CNTT46A")
                .sbd("A101-002")
                .seatNumber(2)
                .examSession(session)
                .build());
        session.getRegistrations().add(StudentRegistration.builder()
                .id(2L)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .classGroup("CNTT46A")
                .sbd("A101-001")
                .seatNumber(1)
                .examSession(session)
                .build());
        session.getRegistrations().add(StudentRegistration.builder()
                .id(3L)
                .mssv("4651050003")
                .fullName("Lê Hoàng Cường")
                .classGroup("CNTT46B")
                .sbd("A101-003")
                .seatNumber(3)
                .examSession(session)
                .build());

        return session;
    }

    @Test
    @DisplayName("exportRollCallExcel returns valid .xlsx with all 10 required columns in Vietnamese A-Z order")
    void exportRollCallExcel_WhenValidSession_ReturnsValidXlsxWithAllRequiredColumnsAndVietnameseOrder() throws Exception {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);

        assertNotNull(excelBytes);
        assertTrue(excelBytes.length > 200);
        assertEquals('P', (char) excelBytes[0]);
        assertEquals('K', (char) excelBytes[1]);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = findHeaderRow(sheet);
            assertNotNull(headerRow, "Header row must exist in attendance sheet");

            List<String> headers = new ArrayList<>();
            for (int c = 0; c < 10; c++) {
                headers.add(headerRow.getCell(c).getStringCellValue());
            }
            assertEquals(List.of("STT", "MSSV", "SBD", "Họ và tên", "Lớp", "Môn thi", "Ngày thi", "Ca thi", "Phòng thi", "Ký tên"), headers);

            int firstDataIdx = headerRow.getRowNum() + 1;
            Row row1 = sheet.getRow(firstDataIdx);
            Row row2 = sheet.getRow(firstDataIdx + 1);
            Row row3 = sheet.getRow(firstDataIdx + 2);

            assertEquals("4651050001", row1.getCell(1).getStringCellValue());
            assertEquals("Nguyễn Văn An", row1.getCell(3).getStringCellValue());
            assertEquals("4651050002", row2.getCell(1).getStringCellValue());
            assertEquals("Trần Thị Bình", row2.getCell(3).getStringCellValue());
            assertEquals("4651050003", row3.getCell(1).getStringCellValue());
            assertEquals("Lê Hoàng Cường", row3.getCell(3).getStringCellValue());
            assertEquals("A101", row1.getCell(8).getStringCellValue());
            assertEquals("20/12/2026", row1.getCell(6).getStringCellValue());
        }
    }

    @Test
    @DisplayName("exportRollCallPDF returns valid OpenPDF document containing all students and Vietnamese labels")
    void exportRollCallPDF_WhenValidSession_ReturnsValidPdfContainingAllStudentsAndColumns() throws Exception {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] pdfBytes = seatingRollCallService.exportRollCallPDF(100L);

        assertNotNull(pdfBytes);
        assertTrue(pdfBytes.length > 500);

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("4651050001"));
        assertTrue(pdfText.contains("Nguyễn Văn An"));
        assertTrue(pdfText.contains("Trần Thị Bình"));
        assertTrue(pdfText.contains("Lê Hoàng Cường"));
        assertTrue(pdfText.contains("A101"));
        assertTrue(pdfText.contains("Triết học Mác - Lênin"));
        assertTrue(pdfText.contains("Ký tên"));
    }

    @Test
    @DisplayName("exportRollCallExcel and exportRollCallPDF guarantee 100% data and ordering consistency")
    void exportRollCallExcelAndPdf_ShouldGuarantee100PercentDataConsistency() throws Exception {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);
        byte[] pdfBytes = seatingRollCallService.exportRollCallPDF(100L);

        String pdfText = extractPdfText(pdfBytes);
        List<String> excelMssvs = new ArrayList<>();
        List<String> excelNames = new ArrayList<>();

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = findHeaderRow(sheet);
            assertNotNull(headerRow);
            for (int r = headerRow.getRowNum() + 1; r <= headerRow.getRowNum() + 3; r++) {
                Row row = sheet.getRow(r);
                excelMssvs.add(row.getCell(1).getStringCellValue());
                excelNames.add(row.getCell(3).getStringCellValue());
            }
        }

        int lastPos = -1;
        for (int i = 0; i < excelMssvs.size(); i++) {
            int posMssv = pdfText.indexOf(excelMssvs.get(i));
            int posName = pdfText.indexOf(excelNames.get(i));
            assertTrue(posMssv >= 0, "PDF must contain MSSV " + excelMssvs.get(i));
            assertTrue(posName >= 0, "PDF must contain full name " + excelNames.get(i));
            assertTrue(posMssv > lastPos, "PDF student order must exactly match Excel order");
            lastPos = posMssv;
        }
    }

    @Test
    @DisplayName("exportRollCallExcel throws ResourceNotFoundException when session does not exist")
    void exportRollCallExcel_WhenSessionNotFound_ThrowsResourceNotFoundException() {
        when(examSessionRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> seatingRollCallService.exportRollCallExcel(999L));
    }

    @Test
    @DisplayName("exportRollCallPDF blocks export with HTTP 400 when room is not assigned")
    void exportRollCallPDF_WhenRoomUnassigned_ThrowsHttp400BusinessException() {
        ExamSession session = buildSampleSession();
        session.setRoom(null);
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> seatingRollCallService.exportRollCallPDF(100L));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().toLowerCase().contains("phòng"));
    }

    @Test
    @DisplayName("exportRollCallExcel blocks export with HTTP 400 when room has no students")
    void exportRollCallExcel_WhenNoStudentsInRoom_ThrowsHttp400BusinessException() {
        ExamSession session = buildSampleSession();
        session.setRegistrations(new ArrayList<>());
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> seatingRollCallService.exportRollCallExcel(100L));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().toLowerCase().contains("thí sinh"));
    }

    @Test
    @DisplayName("exportRollCallPDF blocks export with HTTP 400 when registrations list is null")
    void exportRollCallPDF_WhenRegistrationsNull_ThrowsHttp400BusinessException() {
        ExamSession session = buildSampleSession();
        session.setRegistrations(null);
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> seatingRollCallService.exportRollCallPDF(100L));
        assertEquals(400, ex.getCode());
    }

    @Test
    @DisplayName("exportRoomAttendanceExcel exports attendance by scheduleId and roomId")
    void exportRoomAttendanceExcel_WhenValidScheduleAndRoom_ReturnsValidXlsx() throws Exception {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        byte[] excelBytes = seatingRollCallService.exportRoomAttendanceExcel(10L, 1L);

        assertNotNull(excelBytes);
        assertEquals('P', (char) excelBytes[0]);
        assertEquals('K', (char) excelBytes[1]);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            assertNotNull(findHeaderRow(wb.getSheetAt(0)));
        }
    }

    @Test
    @DisplayName("exportRoomAttendancePDF exports attendance PDF by scheduleId and roomId")
    void exportRoomAttendancePDF_WhenValidScheduleAndRoom_ReturnsValidPdf() throws Exception {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        byte[] pdfBytes = seatingRollCallService.exportRoomAttendancePDF(10L, 1L);

        assertNotNull(pdfBytes);
        String text = extractPdfText(pdfBytes);
        assertTrue(text.contains("A101"));
        assertTrue(text.contains("Nguyễn Văn An"));
    }

    @Test
    @DisplayName("exportRoomAttendancePDF blocks with HTTP 400 when room has no assigned session in schedule")
    void exportRoomAttendancePDF_WhenRoomNotAssignedInSchedule_ThrowsHttp400BusinessException() {
        ExamSession session = buildSampleSession();
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> seatingRollCallService.exportRoomAttendancePDF(10L, 99L));
        assertEquals(400, ex.getCode());
        assertTrue(ex.getMessage().toLowerCase().contains("phân công"));
    }

    @Test
    @DisplayName("exportRollCallExcel deduplicates repeated MSSV and assigns deterministic fallback SBD")
    void exportRollCallExcel_WhenDuplicateMssvAndMissingSbd_DeduplicatesAndAssignsFallbackSbd() throws Exception {
        ExamSession session = buildSampleSession();
        session.getExamSchedule().setStatus("DRAFT");
        session.setRegistrations(new ArrayList<>(List.of(
                StudentRegistration.builder().mssv("4651050010").fullName("Phạm Minh Đức").classGroup("CNTT46A").sbd(null).build(),
                StudentRegistration.builder().mssv("4651050010").fullName("Phạm Minh Đức").classGroup("CNTT46A").sbd("").build(),
                StudentRegistration.builder().mssv("4651050011").fullName("Đặng Thu Hà").classGroup(null).sbd("  ").build()
        )));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = findHeaderRow(sheet);
            assertNotNull(headerRow);
            int start = headerRow.getRowNum() + 1;
            Row first = sheet.getRow(start);
            Row second = sheet.getRow(start + 1);

            assertEquals("4651050010", first.getCell(1).getStringCellValue());
            assertEquals("HK126_A101_001", first.getCell(2).getStringCellValue());
            assertEquals("4651050011", second.getCell(1).getStringCellValue());
            assertEquals("HK126_A101_002", second.getCell(2).getStringCellValue());
            Row afterSecond = sheet.getRow(start + 2);
            assertTrue(afterSecond == null || afterSecond.getCell(1) == null
                    || !"4651050010".equals(afterSecond.getCell(1).getStringCellValue()));
        }
    }

    @Test
    @DisplayName("exportRollCallExcel sorts Vietnamese diacritics and single-word names strictly A-Z")
    void exportRollCallExcel_WhenVietnameseDiacriticsAndSingleWordNames_SortsStrictlyAZ() throws Exception {
        ExamSession session = buildSampleSession();
        session.setRegistrations(new ArrayList<>(List.of(
                StudentRegistration.builder().mssv("4651050022").fullName("Nguyễn Thị Dương").classGroup("CNTT46A").sbd("A101-003").build(),
                StudentRegistration.builder().mssv("4651050021").fullName("Bùi Văn Đạt").classGroup("CNTT46A").sbd("A101-002").build(),
                StudentRegistration.builder().mssv("4651050020").fullName("An").classGroup("CNTT46A").sbd("A101-001").build()
        )));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = findHeaderRow(sheet);
            assertNotNull(headerRow);
            int start = headerRow.getRowNum() + 1;
            assertEquals("An", sheet.getRow(start).getCell(3).getStringCellValue());
            assertEquals("Nguyễn Thị Dương", sheet.getRow(start + 1).getCell(3).getStringCellValue());
            assertEquals("Bùi Văn Đạt", sheet.getRow(start + 2).getCell(3).getStringCellValue());
        }
    }

    @Test
    @DisplayName("exportRoomAttendance exports ALL sessions of a room without omitting students in later sessions")
    void exportRoomAttendanceExcelAndPdf_WhenRoomHasMultipleSessions_ExportsAllSessionsWithoutOmittingStudents() throws Exception {
        ExamSession session1 = buildSampleSession();

        ExamSession session2 = ExamSession.builder()
                .id(101L)
                .examSchedule(session1.getExamSchedule())
                .room(session1.getRoom())
                .subject(Subject.builder().id(6L).subjectCode("IT3011").subjectName("Cấu trúc dữ liệu").build())
                .examDate(LocalDate.of(2026, 12, 21))
                .timeSlot(2)
                .durationMinutes(90)
                .registrations(new ArrayList<>())
                .build();
        session2.getRegistrations().add(StudentRegistration.builder()
                .id(10L)
                .mssv("4651050099")
                .fullName("Phạm Quốc Khánh")
                .classGroup("CNTT46C")
                .sbd("A101-001")
                .seatNumber(1)
                .examSession(session2)
                .build());

        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session2, session1));

        byte[] excelBytes = seatingRollCallService.exportRoomAttendanceExcel(10L, 1L);
        byte[] pdfBytes = seatingRollCallService.exportRoomAttendancePDF(10L, 1L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            assertEquals(2, wb.getNumberOfSheets(), "Excel must include a sheet for every session in the room");
            Row header1 = findHeaderRow(wb.getSheetAt(0));
            Row header2 = findHeaderRow(wb.getSheetAt(1));
            assertNotNull(header1);
            assertNotNull(header2);
            assertEquals("4651050001", wb.getSheetAt(0).getRow(header1.getRowNum() + 1).getCell(1).getStringCellValue());
            assertEquals("4651050099", wb.getSheetAt(1).getRow(header2.getRowNum() + 1).getCell(1).getStringCellValue());
        }

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("4651050001"), "PDF must include students from first session");
        assertTrue(pdfText.contains("4651050099"), "PDF must include students from second session");
        assertTrue(pdfText.contains("Phạm Quốc Khánh"), "PDF must not omit students in later sessions");
        assertTrue(pdfText.contains("Cấu trúc dữ liệu"), "PDF must include second session subject");
    }

    @Test
    @DisplayName("exportRollCall formats actual exam time range using session durationMinutes (e.g. 120m -> 07:00-09:00)")
    void exportRollCallExcelAndPdf_WhenSessionDurationIs120Minutes_FormatsActualTimeRange() throws Exception {
        ExamSession session = buildSampleSession();
        session.setTimeSlot(1);
        session.setDurationMinutes(120);
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);
        byte[] pdfBytes = seatingRollCallService.exportRollCallPDF(100L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            String slotCell = sheet.getRow(header.getRowNum() + 1).getCell(7).getStringCellValue();
            assertEquals("Ca 1 (07:00-09:00)", slotCell);
        }

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("Ca 1 (07:00-09:00)"), "PDF must print 07:00-09:00 for 120-minute slot 1");
        assertFalse(pdfText.contains("07:00-08:30"), "PDF must not hardcode 90-minute end time");
    }

    @Test
    @DisplayName("exportRollCall generates unique non-colliding standardized SBD when another student already holds HK126_A101_001")
    void exportRollCallExcel_WhenMissingSbdCollidesWithExistingSbd_GeneratesUniqueNonCollidingSbd() throws Exception {
        ExamSession session = buildSampleSession();
        session.getExamSchedule().setStatus("DRAFT");
        session.setRegistrations(new ArrayList<>(List.of(
                StudentRegistration.builder().mssv("4651050001").fullName("Nguyễn Văn An").classGroup("CNTT46A").sbd(null).build(),
                StudentRegistration.builder().mssv("4651050002").fullName("Trần Thị Bình").classGroup("CNTT46A").sbd("HK126_A101_001").build(),
                StudentRegistration.builder().mssv("4651050003").fullName("Lê Hoàng Cường").classGroup("CNTT46A").sbd(" ").build()
        )));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;

            String sbd1 = sheet.getRow(start).getCell(2).getStringCellValue();
            String sbd2 = sheet.getRow(start + 1).getCell(2).getStringCellValue();
            String sbd3 = sheet.getRow(start + 2).getCell(2).getStringCellValue();

            assertEquals("HK126_A101_002", sbd1, "Missing SBD must skip already-used HK126_A101_001");
            assertEquals("HK126_A101_001", sbd2, "Existing SBD HK126_A101_001 must be preserved");
            assertEquals("HK126_A101_003", sbd3, "Next missing SBD must advance without collision");
            assertEquals(3, java.util.Set.of(sbd1, sbd2, sbd3).size(), "All SBDs in room must be strictly unique");
        }
    }

    @Test
    @DisplayName("[P1] exportRollCall uses configured ExamSlotConfig.startTime (08:00, 90m -> 08:00-09:30) in Excel and PDF")
    void exportRollCallExcelAndPdf_WhenCustomSlotConfigStartTimeIs0800_UsesConfiguredStartTime() throws Exception {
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
        seatingRollCallService.setExamTimeframeConfigRepository(timeframeRepo);

        ExamSession session = buildSampleSession();
        session.setTimeSlot(1);
        session.setDurationMinutes(90);
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        byte[] excelBytes = seatingRollCallService.exportRollCallExcel(100L);
        byte[] pdfBytes = seatingRollCallService.exportRollCallPDF(100L);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            assertEquals("Ca 1 (08:00-09:30)", sheet.getRow(header.getRowNum() + 1).getCell(7).getStringCellValue());
        }

        String pdfText = extractPdfText(pdfBytes);
        assertTrue(pdfText.contains("Ca 1 (08:00-09:30)"), "PDF must print configured start time 08:00-09:30");
        assertFalse(pdfText.contains("07:00-08:30"), "PDF must not fall back to hardcoded 07:00 when config exists");

        session.setDurationMinutes(120);
        byte[] excel120 = seatingRollCallService.exportRollCallExcel(100L);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excel120))) {
            Row header = findHeaderRow(wb.getSheetAt(0));
            assertNotNull(header);
            assertEquals("Ca 1 (08:00-10:00)", wb.getSheetAt(0).getRow(header.getRowNum() + 1).getCell(7).getStringCellValue());
        }

        session.setDurationMinutes(0);
        byte[] excelFallbackConfig = seatingRollCallService.exportRollCallExcel(100L);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelFallbackConfig))) {
            Row header = findHeaderRow(wb.getSheetAt(0));
            assertNotNull(header);
            assertEquals("Ca 1 (08:00-09:30)", wb.getSheetAt(0).getRow(header.getRowNum() + 1).getCell(7).getStringCellValue());
        }
    }

    @Test
    @DisplayName("[P2] exportRollCall persists generated SBD to registration so Student Portal matches and adding students never shifts printed SBDs")
    void exportRollCallExcel_WhenMissingSbd_PersistsStableSbdAndPreservesWhenNewStudentAdded() throws Exception {
        ExamSession session = buildSampleSession();
        session.getExamSchedule().setStatus("DRAFT");
        StudentRegistration binh = StudentRegistration.builder()
                .id(11L).mssv("4651050002").fullName("Trần Thị Bình").classGroup("CNTT46A").sbd(null).examSession(session).build();
        StudentRegistration cuong = StudentRegistration.builder()
                .id(12L).mssv("4651050003").fullName("Lê Hoàng Cường").classGroup("CNTT46A").sbd(null).examSession(session).build();
        session.setRegistrations(new ArrayList<>(List.of(cuong, binh)));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        seatingRollCallService.exportRollCallExcel(100L);

        verify(studentRegistrationRepository).saveAll(anyList());
        assertEquals("HK126_A101_001", binh.getSbd(), "Generated SBD must be persisted on StudentRegistration entity");
        assertEquals("HK126_A101_002", cuong.getSbd(), "Generated SBD must be persisted on StudentRegistration entity");

        StudentRegistration anNew = StudentRegistration.builder()
                .id(13L).mssv("4651050001").fullName("Nguyễn Văn An").classGroup("CNTT46A").sbd(null).examSession(session).build();
        session.getRegistrations().add(anNew);

        byte[] secondExcel = seatingRollCallService.exportRollCallExcel(100L);

        assertEquals("HK126_A101_001", binh.getSbd(), "Previously printed SBD of Bình must NEVER shift");
        assertEquals("HK126_A101_002", cuong.getSbd(), "Previously printed SBD of Cường must NEVER shift");
        assertEquals("HK126_A101_003", anNew.getSbd(), "Newly added student receives next unused SBD HK126_A101_003");

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(secondExcel))) {
            Sheet sheet = wb.getSheetAt(0);
            Row header = findHeaderRow(sheet);
            assertNotNull(header);
            int start = header.getRowNum() + 1;
            assertEquals("HK126_A101_003", sheet.getRow(start).getCell(2).getStringCellValue());
            assertEquals("HK126_A101_001", sheet.getRow(start + 1).getCell(2).getStringCellValue());
            assertEquals("HK126_A101_002", sheet.getRow(start + 2).getCell(2).getStringCellValue());
        }
    }


    @Test
    @DisplayName("Room attendance audits one actual SBD write batch, then repeated exports are read-only")
    void exportRoomAttendance_WhenMissingSbd_AuditsOnceAcrossSessionsAndDoesNotReaudit() {
        ExamSession first = buildSampleSession();
        first.getRegistrations().getFirst().setSbd(null);
        ExamSession second = buildSampleSession();
        second.setId(101L);
        second.setTimeSlot(2);
        for (int i = 0; i < second.getRegistrations().size(); i++) {
            var registration = second.getRegistrations().get(i);
            registration.setExamSession(second);
            registration.setId(10L + i);
            registration.setMssv("465105001" + i);
        }
        second.getRegistrations().getFirst().setSbd(null);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(first, second));

        seatingRollCallService.exportRoomAttendanceExcel(10L, 1L);
        seatingRollCallService.exportRoomAttendanceExcel(10L, 1L);

        verify(audit).record("ASSIGN_EXPORT_SBD", "ExamSchedule#10", null,
                "{\"roomId\":1,\"sessionId\":null,\"assignedCount\":2}");
        verify(studentRegistrationRepository, times(2)).saveAll(anyList());
    }

    @Test
    @DisplayName("Published attendance export must not assign SBDs or write an audit")
    void exportRollCall_WhenFreshParentIsPublished_DoesNotWriteSeatsOrAudit() {
        ExamSession session = buildSampleSession();
        session.getRegistrations().getFirst().setSbd(null);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(examSessionRepository.findScheduleIdBySessionId(100L)).thenReturn(Optional.of(10L));
        when(schedules.lockAndFetchScheduleState(10L)).thenReturn(
                java.util.Collections.singletonList(new Object[]{"PUBLISHED", true}));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        assertTrue(seatingRollCallService.exportRollCallExcel(100L).length > 0);

        var readOrder = inOrder(examSessionRepository, schedules);
        readOrder.verify(examSessionRepository).findScheduleIdBySessionId(100L);
        readOrder.verify(schedules).lockAndFetchScheduleState(10L);
        readOrder.verify(examSessionRepository).findById(100L);
        verifyNoInteractions(studentRegistrationRepository, audit);
    }


    @Test
    void historicalDraftExportDoesNotInventOrPersistSbdAndSeatingWritesReject() throws Exception {
        ExamSession session=buildSampleSession();
        session.getExamSchedule().setPolicyVersion(1);
        session.getRegistrations().forEach(reg->reg.setSbd(null));
        org.springframework.test.util.ReflectionTestUtils.setField(seatingRollCallService,"sectionMutation",
                mock(com.ess.modules.solver.optimizer.SectionMutationGuard.class));
        LifecycleSuccessAuditWriter audit=mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));
        byte[] bytes=seatingRollCallService.exportRollCallExcel(100L);
        try(Workbook wb=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Row header=findHeaderRow(wb.getSheetAt(0));
            for(int i=1;i<=session.getRegistrations().size();i++) {
                var cell=wb.getSheetAt(0).getRow(header.getRowNum()+i).getCell(2);
                assertEquals("",new org.apache.poi.ss.usermodel.DataFormatter().formatCellValue(cell));
            }
        }
        assertEquals(409,assertThrows(BusinessException.class,()->seatingRollCallService.generateSBD(100L,"A101")).getCode());
        assertEquals(409,assertThrows(BusinessException.class,()->seatingRollCallService.autoSortAndGenerateSbd(100L)).getCode());
        assertTrue(session.getRegistrations().stream().allMatch(reg->reg.getSbd()==null));
        verifyNoInteractions(studentRegistrationRepository,audit);
    }

    @Test
    void exportRollCall_WhenSessionAppearsAfterScalarLookup_RejectsUnlockedWrite() {
        ExamSession session = buildSampleSession();
        var missing = session.getRegistrations().getFirst();
        missing.setSbd(null);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(examSessionRepository.findScheduleIdBySessionId(100L)).thenReturn(Optional.empty());
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(session));

        var ex = assertThrows(BusinessException.class, () -> seatingRollCallService.exportRollCallExcel(100L));

        assertEquals(409, ex.getCode());
        assertNull(missing.getSbd());
        assertEquals(2, missing.getSeatNumber());
        verifyNoInteractions(schedules, studentRegistrationRepository, audit);
    }

    @Test
    void exportRoomAttendance_WhenScheduleLockHasNoState_DoesNotFallBackToWritableEntity() {
        ExamSession session = buildSampleSession();
        var missing = session.getRegistrations().getFirst();
        missing.setSbd(null);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(schedules.lockAndFetchScheduleState(10L)).thenReturn(List.of());
        when(examSessionRepository.findByExamScheduleId(10L)).thenReturn(List.of(session));

        var ex = assertThrows(BusinessException.class, () -> seatingRollCallService.exportRoomAttendanceExcel(10L, 1L));

        assertEquals(409, ex.getCode());
        assertNull(missing.getSbd());
        verifyNoInteractions(studentRegistrationRepository, audit);
    }

    @Test
    void exportRollCall_WhenFreshParentIsApproved_DoesNotWriteSeatsEvenIfLoadedEntityWasDraft() {
        ExamSession stale = buildSampleSession();
        var missing = stale.getRegistrations().getFirst();
        missing.setSbd(null);
        LifecycleSuccessAuditWriter audit = mock(LifecycleSuccessAuditWriter.class);
        seatingRollCallService.setRoomSeatingAuditWriter(audit);
        when(schedules.lockAndFetchScheduleState(10L)).thenReturn(
                java.util.Collections.singletonList(new Object[]{"APPROVED", false}));
        when(examSessionRepository.findById(100L)).thenReturn(Optional.of(stale));

        assertTrue(seatingRollCallService.exportRollCallExcel(100L).length > 0);

        assertNull(missing.getSbd());
        verifyNoInteractions(studentRegistrationRepository, audit);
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
