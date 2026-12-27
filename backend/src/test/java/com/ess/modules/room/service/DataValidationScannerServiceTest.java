package com.ess.modules.room.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DataValidationScannerServiceTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private SubjectRepository subjectRepository;

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private LecturerBusyTimeRepository lecturerBusyTimeRepository;

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @InjectMocks
    private DataValidationScannerServiceImpl scannerService;

    private Room validTheoryRoom;
    private Room validLabRoom;
    private Student validStudent;
    private Subject validTheorySubject;
    private Invigilator validInvigilator;
    private ExamSchedule activeSchedule;

    @BeforeEach
    void setUp() {
        validTheoryRoom = Room.builder()
                .id(1L).roomCode("A1-101").capacity(45).roomType("STANDARD").floor(1).isActive(true).build();
        validLabRoom = Room.builder()
                .id(2L).roomCode("C3-301").capacity(40).roomType("COMPUTER_ROOM").floor(3).isActive(true).build();
        validStudent = Student.builder()
                .id(1L).studentCode("4651050089").fullName("Nguyễn Thanh Hoàng").build();
        validTheorySubject = Subject.builder()
                .id(1L).subjectCode("1050101").subjectName("Cấu trúc dữ liệu")
                .examFormat("THEORY").specialRoomRequirement("NONE").defaultDuration(90).expectedStudents(80).build();
        validInvigilator = Invigilator.builder()
                .id(1L).teacherCode("GV001").fullName("Trần Văn A").maxDutySlots(8).isActive(true).build();
        activeSchedule = ExamSchedule.builder()
                .id(1L).academicTerm("HK1_2026_2027").status("DRAFT")
                .startDate(LocalDate.of(2026, 12, 10))
                .endDate(LocalDate.of(2026, 12, 24))
                .build();

        lenient().when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom, validLabRoom));
        lenient().when(studentRepository.findAll()).thenReturn(List.of(validStudent));
        lenient().when(subjectRepository.findAll()).thenReturn(List.of(validTheorySubject));
        lenient().when(invigilatorRepository.findAll()).thenReturn(List.of(validInvigilator));
        lenient().when(lecturerBusyTimeRepository.findAll()).thenReturn(Collections.emptyList());
        lenient().when(examScheduleRepository.findAll()).thenReturn(List.of(activeSchedule));
    }

    @Test
    void scannerFlagsEveryNonCampusDurationAndAcceptsExactAllowedOptions() {
        for (int invalid : List.of(59, 75, 105, 121)) {
            validTheorySubject.setDefaultDuration(invalid);
            var result = scannerService.validateAll();
            assertFalse(result.isValid());
            assertEquals(1, result.getTotalErrors());
            assertEquals("defaultDuration", result.getErrors().get(0).getField());
        }
        for (int allowed : List.of(60, 90, 120)) {
            validTheorySubject.setDefaultDuration(allowed);
            var result = scannerService.validateAll();
            assertTrue(result.isValid());
            assertEquals(0, result.getTotalErrors());
        }
    }

    @Test
    @DisplayName("ESS-40: Tập dữ liệu sạch hoàn toàn trả về 0 lỗi và isValid = true")
    void validateAll_CleanDataset_ReturnsValidWithZeroErrors() {
        LecturerBusyTime validBusy = LecturerBusyTime.builder()
                .id(1L).teacherId(1L).busyDate(LocalDate.of(2026, 12, 15)).busySlot(2).build();
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(validBusy));

        ValidationReportDTO report = scannerService.validateAll();

        assertTrue(report.isValid());
        assertEquals(0, report.getTotalErrors());
        assertTrue(report.getErrors().isEmpty());
        assertEquals(6, report.getTotalRecordsScanned());
        assertNotNull(report.getScannedAt());
    }

    @Test
    @DisplayName("ESS-40: Phát hiện phòng thi có sức chứa <= 0 và loại phòng không hợp lệ")
    void validateAll_RoomCapacityNonPositiveAndInvalidType_ReportsErrors() {
        Room zeroCapRoom = Room.builder()
                .id(10L).roomCode("B2-201").capacity(0).roomType("STANDARD").floor(2).isActive(true).build();
        Room negativeCapRoom = Room.builder()
                .id(11L).roomCode("B2-202").capacity(-15).roomType("INVALID_TYPE").floor(0).isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(zeroCapRoom, negativeCapRoom));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertTrue(report.getErrorsByEntity().get("ROOM") >= 4);
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "ROOM".equals(e.getEntity()) && "capacity".equals(e.getField()) && Integer.valueOf(0).equals(e.getRejectedValue())));
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "ROOM".equals(e.getEntity()) && "capacity".equals(e.getField()) && Integer.valueOf(-15).equals(e.getRejectedValue())));
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "ROOM".equals(e.getEntity()) && "roomType".equals(e.getField())));
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "ROOM".equals(e.getEntity()) && "floor".equals(e.getField())));
    }

    @Test
    @DisplayName("ESS-40: Phát hiện trùng mã phòng thi không phân biệt hoa thường")
    void validateAll_DuplicateRoomCodes_ReportsErrorsWithRowNumbers() {
        Room r1 = Room.builder().id(1L).roomCode("A1-101").capacity(40).roomType("STANDARD").floor(1).build();
        Room r2 = Room.builder().id(2L).roomCode("a1-101").capacity(45).roomType("STANDARD").floor(1).build();
        when(roomRepository.findAll()).thenReturn(List.of(r1, r2));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        List<ErrorDetail> dupErrors = report.getErrors().stream()
                .filter(e -> "ROOM".equals(e.getEntity()) && "roomCode".equals(e.getField()))
                .toList();
        assertEquals(2, dupErrors.size());
        assertEquals(1, dupErrors.get(0).getRow());
        assertEquals(2, dupErrors.get(1).getRow());
    }

    @Test
    @DisplayName("ESS-40: Phát hiện trùng MSSV và sinh viên trống họ tên")
    void validateAll_DuplicateStudentCodeAndBlankName_ReportsErrors() {
        Student s1 = Student.builder().id(1L).studentCode("4651050001").fullName("Nguyễn Văn A").build();
        Student s2 = Student.builder().id(2L).studentCode("4651050001").fullName(" ").build();
        when(studentRepository.findAll()).thenReturn(List.of(s1, s2));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(3, report.getErrorsByEntity().get("STUDENT"));
        assertEquals(2, report.getErrors().stream()
                .filter(e -> "STUDENT".equals(e.getEntity()) && "studentCode".equals(e.getField())).count());
        assertEquals(1, report.getErrors().stream()
                .filter(e -> "STUDENT".equals(e.getEntity()) && "fullName".equals(e.getField())).count());
    }

    @Test
    @DisplayName("ESS-40: Phát hiện trùng mã môn học và thời lượng thi không hợp lệ")
    void validateAll_DuplicateSubjectCodeAndInvalidDuration_ReportsErrors() {
        Subject sub1 = Subject.builder()
                .id(1L).subjectCode("IT101").subjectName("Tin học").examFormat("THEORY")
                .specialRoomRequirement("NONE").defaultDuration(90).build();
        Subject sub2 = Subject.builder()
                .id(2L).subjectCode("it101").subjectName("Tin học 2").examFormat("THEORY")
                .specialRoomRequirement("NONE").defaultDuration(0).build();
        when(subjectRepository.findAll()).thenReturn(List.of(sub1, sub2));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(3, report.getErrorsByEntity().get("SUBJECT"));
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "SUBJECT".equals(e.getEntity()) && "defaultDuration".equals(e.getField())));
    }

    @Test
    @DisplayName("ESS-40: Phát hiện trùng mã giảng viên và định mức ca coi thi <= 0")
    void validateAll_DuplicateInvigilatorCodeAndInvalidQuota_ReportsErrors() {
        Invigilator g1 = Invigilator.builder().id(1L).teacherCode("GV01").fullName("Lê A").maxDutySlots(6).build();
        Invigilator g2 = Invigilator.builder().id(2L).teacherCode("gv01").fullName("Lê B").maxDutySlots(0).build();
        when(invigilatorRepository.findAll()).thenReturn(List.of(g1, g2));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(3, report.getErrorsByEntity().get("INVIGILATOR"));
        assertTrue(report.getErrors().stream()
                .anyMatch(e -> "INVIGILATOR".equals(e.getEntity()) && "maxDutySlots".equals(e.getField())));
    }

    @Test
    @DisplayName("ESS-40: Phát hiện môn thực hành / yêu cầu phòng máy khi không có phòng LAB hoặc COMPUTER_ROOM hoạt động")
    void validateAll_PracticeSubjectWithoutLabRoom_ReportsSpecialRoomError() {
        Subject labSubject = Subject.builder()
                .id(2L).subjectCode("IT302").subjectName("Thực hành CSDL")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("COMPUTER_ROOM")
                .defaultDuration(90).expectedStudents(60).build();
        Room inactiveLab = Room.builder()
                .id(3L).roomCode("C3-302").capacity(40).roomType("LAB").floor(3).isActive(false).build();
        when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom, inactiveLab));
        when(subjectRepository.findAll()).thenReturn(List.of(validTheorySubject, labSubject));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(1, report.getTotalErrors());
        ErrorDetail err = report.getErrors().get(0);
        assertEquals("SUBJECT", err.getEntity());
        assertEquals("specialRoomRequirement", err.getField());
        assertEquals(2, err.getRow());
        assertTrue(err.getReason().contains("phòng"));
    }

    @Test
    @DisplayName("ESS-40: Môn thực hành hợp lệ khi hệ thống có phòng LAB hoặc COMPUTER_ROOM đang hoạt động")
    void validateAll_PracticeSubjectWithActiveLabRoom_ReturnsValid() {
        Subject labSubject = Subject.builder()
                .id(2L).subjectCode("IT302").subjectName("Thực hành CSDL")
                .examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB")
                .defaultDuration(90).expectedStudents(60).build();
        Room dedicated = Room.builder().id(7L).roomCode("TH-01").roomType("LAB").capacity(60).floor(1).isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom,dedicated));
        when(subjectRepository.findAll()).thenReturn(List.of(validTheorySubject, labSubject));

        ValidationReportDTO report = scannerService.validateAll();

        assertTrue(report.isValid());
        assertEquals(0, report.getTotalErrors());
    }

    @Test
    @DisplayName("Legacy SPECIAL_ROOM conflicts even with an active auditorium")
    void validateAll_SpecialRoomSubjectWithActiveAuditorium_ReportsConflict() {
        Room auditorium = Room.builder()
                .id(5L).roomCode("HT-01").capacity(120).roomType("AUDITORIUM").floor(1).isActive(true).build();
        Subject specialSub = Subject.builder()
                .id(3L).subjectCode("ART101").subjectName("Vẽ kỹ thuật")
                .examFormat("ESSAY").specialRoomRequirement("SPECIAL_ROOM")
                .defaultDuration(90).expectedStudents(80).build();
        when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom, auditorium));
        when(subjectRepository.findAll()).thenReturn(List.of(validTheorySubject, specialSub));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(1, report.getTotalErrors());
        assertEquals("specialRoomRequirement", report.getErrors().get(0).getField());
    }

    @Test
    @DisplayName("ESS-40 / ESS-41: Môn yêu cầu SPECIAL_ROOM báo lỗi khi không có phòng LAB, COMPUTER_ROOM hoặc AUDITORIUM")
    void validateAll_SpecialRoomSubjectWithoutSpecialRooms_ReportsError() {
        Subject specialSub = Subject.builder()
                .id(3L).subjectCode("ART101").subjectName("Vẽ kỹ thuật")
                .examFormat("ESSAY").specialRoomRequirement("SPECIAL_ROOM")
                .defaultDuration(90).expectedStudents(80).build();
        when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom));
        when(subjectRepository.findAll()).thenReturn(List.of(validTheorySubject, specialSub));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(1, report.getTotalErrors());
        assertEquals("specialRoomRequirement", report.getErrors().get(0).getField());
    }

    @Test
    @DisplayName("ESS-40: Phát hiện lịch bận giảng viên ngoài khung ngày kỳ thi")
    void validateAll_BusyTimeOutsideExamDateWindow_ReportsError() {
        LecturerBusyTime beforeStart = LecturerBusyTime.builder()
                .id(1L).teacherId(1L).busyDate(LocalDate.of(2026, 12, 1)).busySlot(1).build();
        LecturerBusyTime afterEnd = LecturerBusyTime.builder()
                .id(2L).teacherId(1L).busyDate(LocalDate.of(2026, 12, 30)).busySlot(2).build();
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(beforeStart, afterEnd));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(2, report.getErrorsByEntity().get("BUSY_TIME"));
        assertTrue(report.getErrors().stream()
                .allMatch(e -> "BUSY_TIME".equals(e.getEntity()) && "busyDate".equals(e.getField())));
    }

    @Test
    @DisplayName("ESS-40: Phát hiện lịch bận trỏ tới giảng viên không tồn tại hoặc ca thi không thuộc 1..4")
    void validateAll_BusyTimeInvalidTeacherOrSlot_ReportsErrors() {
        LecturerBusyTime orphanTeacher = LecturerBusyTime.builder()
                .id(1L).teacherId(999L).busyDate(LocalDate.of(2026, 12, 15)).busySlot(2).build();
        LecturerBusyTime invalidSlot = LecturerBusyTime.builder()
                .id(2L).teacherId(1L).busyDate(LocalDate.of(2026, 12, 15)).busySlot(5).build();
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(orphanTeacher, invalidSlot));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(2, report.getErrorsByEntity().get("BUSY_TIME"));
        assertTrue(report.getErrors().stream().anyMatch(e -> "teacherId".equals(e.getField())));
        assertTrue(report.getErrors().stream().anyMatch(e -> "busySlot".equals(e.getField())));
    }

    @Test
    @DisplayName("ESS-40: Hiệu năng quét nhanh trên tập dữ liệu lớn 600 sinh viên (O(N))")
    void validateAll_LargeDataset600Students_CompletesQuickly() {
        List<Student> students = new ArrayList<>(600);
        for (int i = 1; i <= 600; i++) {
            students.add(Student.builder()
                    .id((long) i)
                    .studentCode(String.format("465105%04d", i))
                    .fullName("Sinh viên " + i)
                    .build());
        }
        when(studentRepository.findAll()).thenReturn(students);

        ValidationReportDTO report = scannerService.validateAll();

        assertTrue(report.isValid());
        assertEquals(0, report.getTotalErrors());
        assertTrue(report.getTotalRecordsScanned() >= 600);
        assertTrue(report.getScanDurationMs() < 1000, "Quét 600+ bản ghi phải hoàn thành dưới 1 giây");
    }

    @Test
    @DisplayName("ESS-40: Lịch bận cho kỳ mới không bị báo lỗi oan khi DB chỉ còn lịch thi cũ (PUBLISHED/ARCHIVED/COMPLETED)")
    void validateAll_BusyTimeForUpcomingTermWithOnlyFinalizedSchedules_DoesNotFalsePositive() {
        ExamSchedule oldPublished = ExamSchedule.builder()
                .id(1L).academicTerm("HK2_2025_2026").status("PUBLISHED")
                .startDate(LocalDate.of(2026, 6, 1)).endDate(LocalDate.of(2026, 6, 15)).build();
        ExamSchedule oldArchived = ExamSchedule.builder()
                .id(2L).academicTerm("HK1_2025_2026").status("ARCHIVED")
                .startDate(LocalDate.of(2025, 12, 1)).endDate(LocalDate.of(2025, 12, 15)).build();
        LecturerBusyTime upcomingBusy = LecturerBusyTime.builder()
                .id(1L).teacherId(1L).busyDate(LocalDate.of(2026, 12, 20)).busySlot(1).build();

        when(examScheduleRepository.findAll()).thenReturn(List.of(oldPublished, oldArchived));
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(upcomingBusy));

        ValidationReportDTO report = scannerService.validateAll();

        assertTrue(report.isValid());
        assertEquals(0, report.getTotalErrors());
    }

    @Test
    @DisplayName("ESS-40: Chỉ đối chiếu khung ngày lịch bận theo đợt thi đang lập kế hoạch (bỏ qua đợt thi cũ đã PUBLISHED)")
    void validateAll_BusyTimeValidatedAgainstActiveDraftScheduleIgnoringOldSchedules() {
        ExamSchedule oldPublished = ExamSchedule.builder()
                .id(1L).academicTerm("HK2_2025_2026").status("PUBLISHED")
                .startDate(LocalDate.of(2026, 6, 1)).endDate(LocalDate.of(2026, 6, 15)).build();
        LecturerBusyTime staleBusyFromOldTerm = LecturerBusyTime.builder()
                .id(1L).teacherId(1L).busyDate(LocalDate.of(2026, 6, 5)).busySlot(2).build();

        when(examScheduleRepository.findAll()).thenReturn(List.of(oldPublished, activeSchedule));
        when(lecturerBusyTimeRepository.findAll()).thenReturn(List.of(staleBusyFromOldTerm));

        ValidationReportDTO report = scannerService.validateAll();

        assertFalse(report.isValid());
        assertEquals(1, report.getErrorsByEntity().get("BUSY_TIME"));
        assertEquals("busyDate", report.getErrors().get(0).getField());
    }

    @Test
    @DisplayName("ESS-40: getLatestValidationReport luôn quét trực tiếp DB để không trả dữ liệu cũ sau khi sửa inline-edit")
    void getLatestValidationReport_AlwaysScansFreshDataFromDatabase() {
        Room brokenRoom = Room.builder()
                .id(99L).roomCode("B1-101").capacity(0).roomType("STANDARD").floor(1).isActive(true).build();
        when(roomRepository.findAll())
                .thenReturn(List.of(brokenRoom))
                .thenReturn(List.of(validTheoryRoom, validLabRoom));

        ValidationReportDTO first = scannerService.getLatestValidationReport();
        assertFalse(first.isValid());
        assertEquals(1, first.getTotalErrors());

        ValidationReportDTO afterFix = scannerService.getLatestValidationReport();
        assertTrue(afterFix.isValid());
        assertEquals(0, afterFix.getTotalErrors());
        verify(roomRepository, times(2)).findAll();
    }
    @Test void campusExplicitLabRefusesComputerRoomForPracticalAndOral() {
        var practical=Subject.builder().id(71L).subjectCode("TH71").subjectName("TH").examFormat("COMPUTER_PRACTICE").specialRoomRequirement("LAB").defaultDuration(90).expectedStudents(20).build();
        var oral=Subject.builder().id(72L).subjectCode("VD72").subjectName("VD").examFormat("ORAL").specialRoomRequirement("LAB").defaultDuration(90).expectedStudents(20).build();
        Room machine=Room.builder().id(73L).roomCode("MAY73").roomType("COMPUTER_ROOM").capacity(40).floor(1).isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(validTheoryRoom,machine));
        when(subjectRepository.findAll()).thenReturn(List.of(practical,oral));
        var report=scannerService.validateAll();
        assertFalse(report.isValid());
        assertEquals(2,report.getErrors().stream().filter(e->"specialRoomRequirement".equals(e.getField())).count());
    }
}
