package com.ess.modules.room.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import com.ess.modules.room.service.InlineEditService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.SubjectService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MasterDataControllerTest {

    @Mock
    private RoomService roomService;

    @Mock
    private InlineEditService inlineEditService;

    @Mock
    private DataValidationScannerService dataValidationScannerService;

    @Mock
    private LecturerExcelImportService lecturerExcelImportService;

    @Mock
    private SubjectService subjectService;

    @InjectMocks
    private MasterDataController controller;

    @Test
    void roomImportAliasDelegatesToRoomService() throws NoSuchMethodException {
        MockMultipartFile file = new MockMultipartFile("file", "rooms.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[]{1, 2, 3});
        when(roomService.importRoomsExcel(file)).thenReturn(3);

        ResponseEntity<?> response = controller.importRoomsExcel(file);

        assertEquals(200, response.getStatusCode().value());
        assertInstanceOf(ApiResponse.class, response.getBody());
        assertEquals(3, ((ApiResponse<?>) response.getBody()).getData());
        verify(roomService).importRoomsExcel(file);
        PreAuthorize authorization = MasterDataController.class
                .getMethod("importRoomsExcel", MultipartFile.class)
                .getAnnotation(PreAuthorize.class);
        assertNotNull(authorization);
        assertEquals("hasRole('EXAM_OFFICER')", authorization.value());
    }

    @Test
    void validateAllMasterData_ReturnsValidationReportAndChecksRbac() throws NoSuchMethodException {
        ValidationReportDTO report = ValidationReportDTO.builder()
                .isValid(true)
                .totalErrors(0)
                .totalRecordsScanned(10)
                .errorsByEntity(Map.of())
                .errors(List.of())
                .build();
        when(dataValidationScannerService.validateAll()).thenReturn(report);

        ResponseEntity<ApiResponse<ValidationReportDTO>> response = controller.validateAllMasterData();

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().isSuccess());
        assertTrue(response.getBody().getData().isValid());
        assertTrue(response.getBody().getMessage().contains("cấu trúc"));
        assertTrue(response.getBody().getMessage().contains("khả năng sinh lịch"));
        assertFalse(response.getBody().getMessage().contains("sẵn sàng xếp lịch"));
        verify(dataValidationScannerService).validateAll();

        PreAuthorize auth = MasterDataController.class
                .getMethod("validateAllMasterData")
                .getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertEquals("hasRole('EXAM_OFFICER')", auth.value());
    }

    @Test
    void getValidationReport_ReturnsLatestReportAndChecksRbac() throws NoSuchMethodException {
        ValidationReportDTO report = ValidationReportDTO.builder()
                .isValid(false)
                .totalErrors(2)
                .totalRecordsScanned(12)
                .errorsByEntity(Map.of("ROOM", 2))
                .errors(List.of())
                .build();
        when(dataValidationScannerService.getLatestValidationReport()).thenReturn(report);

        ResponseEntity<ApiResponse<ValidationReportDTO>> response = controller.getValidationReport();

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(2, response.getBody().getData().getTotalErrors());
        verify(dataValidationScannerService).getLatestValidationReport();

        PreAuthorize auth = MasterDataController.class
                .getMethod("getValidationReport")
                .getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertEquals("hasAnyRole('ADMIN', 'EXAM_OFFICER')", auth.value());
    }
}
