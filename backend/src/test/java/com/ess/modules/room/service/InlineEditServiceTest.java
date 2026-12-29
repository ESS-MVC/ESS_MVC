package com.ess.modules.room.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.InlineEditDTO;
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
import org.springframework.test.util.ReflectionTestUtils;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InlineEditServiceTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private SubjectRepository subjectRepository;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private CatalogIdentityGuard catalogIdentityGuard;

    @InjectMocks
    private InlineEditServiceImpl inlineEditService;

    private Room invalidRoom;

    @Test
    void inlineSubjectCodeChangeCannotBypassReferenceGuard() {
        var subject=Subject.builder().id(71L).subjectCode("OLD").subjectName("Môn").defaultDuration(90).build();
        when(subjectRepository.findById(71L)).thenReturn(Optional.of(subject));
        doThrow(new BusinessException(409,"referenced"))
                .when(catalogIdentityGuard).requireSubjectCodeChangeAllowed(71L,"OLD","NEW");
        var payload=InlineEditDTO.builder().entityType("SUBJECT").entityId(71L).fieldName("subjectCode").newValue("NEW").build();
        assertEquals(409,assertThrows(BusinessException.class, () -> inlineEditService.applyInlineEdit(payload)).getCode());
        assertEquals("OLD",subject.getSubjectCode());
        verify(subjectRepository,never()).save(any());
    }

    @Test
    void storedStudentCodeCannotBypassNativeIdentityRestriction() {
        var student = Student.builder().id(72L).studentCode("SV01").fullName("Synthetic Student").build();
        when(studentRepository.findById(72L)).thenReturn(Optional.of(student));
        var payload = InlineEditDTO.builder().entityType("STUDENT").entityId(72L)
                .fieldName("studentCode").newValue("SV02").build();
        assertEquals(409, assertThrows(BusinessException.class, () -> inlineEditService.applyInlineEdit(payload)).getCode());
        assertEquals("SV01", student.getStudentCode());
        verify(studentRepository, never()).save(any());
    }

    @Test
    void storedTeacherCodeCannotBypassNativeIdentityRestriction() {
        var teacher = Invigilator.builder().id(73L).teacherCode("GV01").fullName("Synthetic Teacher").build();
        when(invigilatorRepository.findById(73L)).thenReturn(Optional.of(teacher));
        var payload = InlineEditDTO.builder().entityType("INVIGILATOR").entityId(73L)
                .fieldName("teacherCode").newValue("GV02").build();
        assertEquals(409, assertThrows(BusinessException.class, () -> inlineEditService.applyInlineEdit(payload)).getCode());
        assertEquals("GV01", teacher.getTeacherCode());
        verify(invigilatorRepository, never()).save(any());
    }

    @Test
    void confirmationAcquiresMutationGateBeforeReadingMasterData() {
        var gate=mock(ScheduleTimeBlockService.class);
        ReflectionTestUtils.setField(inlineEditService,"schedulingPolicyGate",gate);
        assertTrue(inlineEditService.confirmClean().isConfirmed());
        var ordered=inOrder(gate,roomRepository);
        ordered.verify(gate).lockForMutation();
        ordered.verify(roomRepository).findAll();
    }

    @BeforeEach
    void setUp() {
        invalidRoom = Room.builder()
                .id(1L)
                .roomCode("A1.101")
                .capacity(0)
                .roomType("STANDARD")
                .building("Giảng đường A1")
                .floor(1)
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("Sửa sức chứa phòng từ <= 0 thành 50 -> trả về valid ngay lập tức và lưu DB")
    void applyInlineEdit_RoomCapacityFixedTo50_ReturnsValidImmediately() {
        when(roomRepository.findById(1L)).thenReturn(Optional.of(invalidRoom));
        when(roomRepository.save(any(Room.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roomRepository.findAll()).thenAnswer(inv -> List.of(invalidRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());

        InlineEditDTO payload = InlineEditDTO.builder()
                .entityType("ROOM")
                .entityId(1L)
                .fieldName("capacity")
                .newValue(50)
                .build();

        InlineEditResultDTO result = inlineEditService.applyInlineEdit(payload);

        assertTrue(result.isValid());
        assertEquals(50, invalidRoom.getCapacity());
        assertEquals(0, result.getRemainingErrors());
        verify(roomRepository, times(1)).save(invalidRoom);
    }

    @Test
    @DisplayName("Sửa sức chứa phòng thành <= 0 -> trả về invalid và không lưu DB")
    void applyInlineEdit_RoomCapacityNonPositive_ReturnsInvalidWithoutSaving() {
        when(roomRepository.findById(1L)).thenReturn(Optional.of(invalidRoom));
        when(roomRepository.findAll()).thenReturn(List.of(invalidRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());

        InlineEditDTO payload = InlineEditDTO.builder()
                .entityType("ROOM")
                .entityId(1L)
                .fieldName("capacity")
                .newValue(-10)
                .build();

        InlineEditResultDTO result = inlineEditService.applyInlineEdit(payload);

        assertFalse(result.isValid());
        assertEquals(1, result.getRemainingErrors());
        verify(roomRepository, never()).save(any());
    }

    @Test
    @DisplayName("Phase 2: Chặn số thập phân khi inline-edit sức chứa và phát hiện roomType không hợp lệ")
    void applyInlineEdit_DecimalCapacityRejected_AndInvalidRoomTypeDetected() {
        Room badTypeRoom = Room.builder()
                .id(1L).roomCode("A1.101").capacity(40).floor(1).roomType("INVALID_TYPE").isActive(true).build();
        when(roomRepository.findById(1L)).thenReturn(Optional.of(badTypeRoom));
        when(roomRepository.findAll()).thenReturn(List.of(badTypeRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());

        InlineEditResultDTO decimalRes = inlineEditService.applyInlineEdit(InlineEditDTO.builder()
                .entityType("ROOM").entityId(1L).fieldName("capacity").newValue(45.5).build());
        assertFalse(decimalRes.isValid());
        verify(roomRepository, never()).save(any());

        DataScanReportDTO scan = inlineEditService.scanMasterData();
        assertEquals(1, scan.getRoomErrors());
        assertEquals("roomType", scan.getIssues().get(0).getFieldName());
    }

    @Test
    @DisplayName("Phase 2: confirmClean kiểm tra deep validation và ghi nhận Audit Log")
    void confirmClean_ChecksDeepValidationAndRecordsAuditLog() {
        Room cleanRoom = Room.builder()
                .id(1L).roomCode("A1.101").capacity(40).floor(1).roomType("STANDARD").isActive(true).build();
        when(roomRepository.findAll()).thenReturn(List.of(cleanRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());
        when(roomRepository.count()).thenReturn(1L);

        DataValidationScannerService scanner = mock(DataValidationScannerService.class);
        com.ess.modules.admin.service.AuditLogService auditLogService = mock(com.ess.modules.admin.service.AuditLogService.class);
        inlineEditService.setDataValidationScannerService(scanner);
        inlineEditService.setAuditLogService(auditLogService);

        when(scanner.validateAll()).thenReturn(com.ess.modules.room.dto.ValidationReportDTO.builder()
                .totalErrors(2).build());
        assertThrows(BusinessException.class, () -> inlineEditService.confirmClean());
        verify(auditLogService, never()).recordDiffAudit(any(), any(), any(), any());

        when(scanner.validateAll()).thenReturn(com.ess.modules.room.dto.ValidationReportDTO.builder()
                .totalErrors(0).build());
        ConfirmCleanResponseDTO res = inlineEditService.confirmClean();
        assertTrue(res.isConfirmed());
        verify(auditLogService, times(1)).recordDiffAudit(eq("CONFIRM_MASTER_DATA_CLEAN"), eq("MasterData"), isNull(), any());
    }

    @Test
    @DisplayName("Quét dữ liệu đầu vào phát hiện đủ lỗi từ Phòng, Sinh viên, Môn học và Giảng viên")
    void scanMasterData_DetectsErrorsAcrossAllEntities() {
        Student badStudent = Student.builder().id(2L).studentCode("SV01").fullName(" ").build();
        Subject badSubject = Subject.builder().id(3L).subjectCode("IT101").subjectName("CSDL").defaultDuration(0).build();
        Invigilator badInvigilator = Invigilator.builder().id(4L).teacherCode("GV01").fullName("Nguyen A").maxDutySlots(0).build();

        when(roomRepository.findAll()).thenReturn(List.of(invalidRoom));
        when(studentRepository.findAll()).thenReturn(List.of(badStudent));
        when(subjectRepository.findAll()).thenReturn(List.of(badSubject));
        when(invigilatorRepository.findAll()).thenReturn(List.of(badInvigilator));

        DataScanReportDTO report = inlineEditService.scanMasterData();

        assertEquals(4, report.getTotalErrors());
        assertEquals(1, report.getRoomErrors());
        assertEquals(1, report.getStudentErrors());
        assertEquals(1, report.getSubjectErrors());
        assertEquals(1, report.getInvigilatorErrors());
        assertFalse(report.isCanConfirmClean());
        assertEquals(4, report.getIssues().size());
    }

    @Test
    @DisplayName("Chặn confirm-clean (ném BusinessException -> HTTP 400) khi vẫn còn lỗi dữ liệu")
    void confirmClean_WithRemainingErrors_ThrowsBusinessException() {
        when(roomRepository.findAll()).thenReturn(List.of(invalidRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());

        BusinessException ex = assertThrows(BusinessException.class, () -> inlineEditService.confirmClean());
        assertTrue(ex.getMessage().contains("1 lỗi"));
    }

    @Test
    @DisplayName("Cho phép confirm-clean thành công khi 100% dữ liệu sạch (0 lỗi)")
    void confirmClean_WithZeroErrors_ReturnsConfirmedResponse() {
        Room cleanRoom = Room.builder().id(1L).roomCode("A1.101").capacity(45).roomType("STANDARD").floor(1).build();
        when(roomRepository.findAll()).thenReturn(List.of(cleanRoom));
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenReturn(Collections.emptyList());
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());
        when(roomRepository.count()).thenReturn(1L);
        when(studentRepository.count()).thenReturn(10L);
        when(subjectRepository.count()).thenReturn(5L);
        when(invigilatorRepository.count()).thenReturn(4L);

        ConfirmCleanResponseDTO response = inlineEditService.confirmClean();

        assertTrue(response.isConfirmed());
        assertEquals(20, response.getTotalCheckedRecords());
        assertNotNull(response.getConfirmedAt());
    }

    @Test
    @DisplayName("Sửa thời lượng môn học hợp lệ và chặn trùng mã môn")
    void applyInlineEdit_SubjectDurationAndDuplicateCode() {
        Subject subject = Subject.builder().id(3L).subjectCode("IT101").subjectName("CSDL").defaultDuration(0).build();
        Subject other = Subject.builder().id(4L).subjectCode("IT102").subjectName("Mạng").defaultDuration(90).build();

        when(subjectRepository.findById(3L)).thenReturn(Optional.of(subject));
        when(subjectRepository.findBySubjectCode("IT102")).thenReturn(Optional.of(other));
        when(roomRepository.findAll()).thenReturn(Collections.emptyList());
        when(studentRepository.findAll()).thenReturn(Collections.emptyList());
        when(subjectRepository.findAll()).thenAnswer(inv -> List.of(subject, other));
        when(invigilatorRepository.findAll()).thenReturn(Collections.emptyList());

        InlineEditResultDTO dupResult = inlineEditService.applyInlineEdit(
                InlineEditDTO.builder().entityType("SUBJECT").entityId(3L).fieldName("subjectCode").newValue("IT102").build()
        );
        assertFalse(dupResult.isValid());
        verify(subjectRepository, never()).save(any());

        when(subjectRepository.save(any(Subject.class))).thenAnswer(inv -> inv.getArgument(0));
        InlineEditResultDTO okResult = inlineEditService.applyInlineEdit(
                InlineEditDTO.builder().entityType("SUBJECT").entityId(3L).fieldName("defaultDuration").newValue(90).build()
        );
        assertTrue(okResult.isValid());
        assertEquals(90, subject.getDefaultDuration());
        assertEquals(0, okResult.getRemainingErrors());
    }
}
