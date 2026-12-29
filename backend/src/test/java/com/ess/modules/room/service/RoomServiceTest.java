package com.ess.modules.room.service;

import com.ess.common.dto.ErrorDetail;                      
import com.ess.common.dto.PageResponse;                     
import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;            
import org.springframework.data.domain.PageRequest;         
import org.springframework.data.domain.Pageable;            
import org.springframework.data.domain.Sort;                
import org.springframework.data.jpa.domain.Specification;   
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private RoomValidator roomValidator;

    @InjectMocks
    private RoomService roomService;

    private Room sampleRoom;

    @BeforeEach
    void setUp() {
        sampleRoom = Room.builder()
                .id(1L)
                .roomCode("A101")
                .capacity(50)
                .roomType(RoomType.STANDARD.name())
                .building("A")
                .floor(1)
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("Lấy danh sách tất cả phòng thi thành công")
    void testGetAllRooms_Success() {
        when(roomRepository.findAll()).thenReturn(Collections.singletonList(sampleRoom));

        List<RoomDTO> rooms = roomService.getAllRooms();

        assertNotNull(rooms);
        assertEquals(1, rooms.size());
        assertEquals("A101", rooms.get(0).getRoomCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void drawingExcelExportPreservesHistoryButNewImportRejectsDrawing() throws IOException {
        sampleRoom.setRoomType(RoomType.DRAWING.name());
        sampleRoom.setActive(false);
        when(roomRepository.findAll(any(Specification.class), any(Sort.class))).thenReturn(List.of(sampleRoom));

        byte[] bytes = roomService.exportRoomsExcel("A", RoomType.DRAWING);
        try (var workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            var sheet = workbook.getSheetAt(0);
            assertEquals("Loại phòng", sheet.getRow(0).getCell(2).getStringCellValue());
            assertEquals("DRAWING", sheet.getRow(1).getCell(2).getStringCellValue());
            assertEquals("FALSE", sheet.getRow(1).getCell(5).getStringCellValue());
            sheet.getRow(1).getCell(2).setCellValue("Phòng vẽ");
            // Upload a separately named room, using the same XLSX as an import template.
            sheet.getRow(1).getCell(0).setCellValue("A-NEW-DRAWING");
            try (var out = new ByteArrayOutputStream()) {
                workbook.write(out);
                assertThrows(BusinessException.class, () -> roomService.importRoomsExcel(new MockMultipartFile(
                        "file", "drawing.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        out.toByteArray())));
                verify(roomRepository, never()).saveAll(anyList());
            }
            // Export layout still supports a compliant import and preserves capacity and inactivity.
            sheet.getRow(1).getCell(2).setCellValue("LAB");
            try (var out = new ByteArrayOutputStream()) {
                workbook.write(out);
                assertEquals(1, roomService.importRoomsExcel(new MockMultipartFile(
                        "file", "campus.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        out.toByteArray())));
            }
        }
        verify(roomRepository).saveAll(argThat(rows -> {
            Room saved = rows.iterator().next();
            return saved.getRoomCode().equals("A-NEW-DRAWING") && saved.getCapacity() == 50
                    && saved.getRoomType().equals("LAB") && !saved.isActive();
        }));
    }

    // ===== MỚI: BUG-26 - lọc và phân trang =====

    @Test
    @DisplayName("Tìm phòng thi có phân trang trả về PageResponse đúng thông tin")
    @SuppressWarnings("unchecked")
    void testSearchRooms_ReturnsPageResponse() {
        when(roomRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(sampleRoom), PageRequest.of(0, 10), 1));

        PageResponse<RoomDTO> result = roomService.searchRooms("A", RoomType.STANDARD, 0, 10);

        assertAll(
                () -> assertEquals(1, result.getItems().size()),
                () -> assertEquals("A101", result.getItems().get(0).getRoomCode()),
                () -> assertEquals(0, result.getPage()),
                () -> assertEquals(10, result.getSize()),
                () -> assertEquals(1, result.getTotalElements()),
                () -> assertEquals(1, result.getTotalPages()));
    }

    @Test
    @DisplayName("Tìm phòng thi không phân trang trả về danh sách theo bộ lọc")
    @SuppressWarnings("unchecked")
    void testSearchAllRooms_ReturnsList() {
        when(roomRepository.findAll(any(Specification.class), any(Sort.class)))
                .thenReturn(List.of(sampleRoom));

        List<RoomDTO> result = roomService.searchAllRooms("A", null);

        assertEquals(1, result.size());
        assertEquals("A101", result.get(0).getRoomCode());
    }

    @Test
    @DisplayName("Tạo mới phòng thi thành công với thông tin hợp lệ")
    void testCreateRoom_Success() {
        RoomDTO dto = RoomDTO.builder()
                .roomCode("B202")
                .capacity(60)
                .roomType(RoomType.STANDARD)
                .building("B")
                .floor(2)
                .isActive(true)
                .build();

        when(roomRepository.existsByRoomCode("B202")).thenReturn(false);
        when(roomRepository.save(any(Room.class))).thenAnswer(invocation -> {
            Room r = invocation.getArgument(0);
            r.setId(2L);
            return r;
        });

        RoomDTO created = roomService.createRoom(dto);

        assertNotNull(created);
        assertEquals("B202", created.getRoomCode());
        assertEquals(60, created.getCapacity());
        verify(roomValidator, times(1)).validateRoomCapacity(dto);
        verify(roomRepository, times(1)).save(any(Room.class));
    }

    @Test
    @DisplayName("Chặn tạo phòng thi khi trùng mã phòng -> 409 Conflict")   // SỬA
    void testCreateRoom_DuplicateCode_ThrowsException() {
        RoomDTO dto = RoomDTO.builder()
                .roomCode("A101")
                .capacity(50)
                .build();

        when(roomRepository.existsByRoomCode("A101")).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> roomService.createRoom(dto));

        assertEquals(409, exception.getCode());                              
        verify(roomRepository, never()).save(any());
    }

    @Test
    @DisplayName("Cập nhật mã phòng thi và chuẩn hóa mã")
    void updateRoom_ChangesRoomCode() {
        when(roomRepository.findById(1L)).thenReturn(Optional.of(sampleRoom));
        when(roomRepository.save(any(Room.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RoomDTO updated = roomService.updateRoom(1L, RoomDTO.builder()
                .roomCode(" b205 ")
                .capacity(60)
                .build());

        assertEquals("B205", updated.getRoomCode());
        verify(roomRepository).findByRoomCode("B205");
        verify(roomRepository).save(sampleRoom);
    }

    @Test
    @DisplayName("Chặn cập nhật mã phòng thi đã được phòng khác sử dụng -> 409")   // SỬA
    void updateRoom_DuplicateRoomCode_ThrowsException() {
        Room otherRoom = Room.builder().id(2L).roomCode("B205").build();
        when(roomRepository.findById(1L)).thenReturn(Optional.of(sampleRoom));
        when(roomRepository.findByRoomCode("B205")).thenReturn(Optional.of(otherRoom));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> roomService.updateRoom(1L, RoomDTO.builder()
                        .roomCode("B205")
                        .capacity(60)
                        .build()));

        assertEquals(409, exception.getCode());                              
        verify(roomRepository, never()).save(any(Room.class));
    }

    @Test
    @DisplayName("Import Excel lưu đúng loại phòng máy tính")
    void importRoomsExcel_PreservesRoomType() throws IOException {
        MockMultipartFile file = createExcel(
                new String[]{"Mã phòng", "Sức chứa", "Loại phòng"},
                new Object[]{"C301", "35.0", "Phòng máy tính"});
        when(roomRepository.existsByRoomCode("C301")).thenReturn(false);
        when(roomRepository.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));

        int imported = roomService.importRoomsExcel(file);

        assertEquals(1, imported);
        verify(roomRepository).saveAll(argThat(rooms ->
                StreamSupport.stream(rooms.spliterator(), false)
                        .anyMatch(room -> room.getRoomCode().equals("C301")
                                && room.getCapacity() == 35
                                && room.getRoomType().equals("COMPUTER_ROOM"))));
    }

    @Test
    @DisplayName("Import Excel rejects unsupported room types")
    void importRoomsExcel_RejectsUnsupportedRoomType() throws IOException {
        MockMultipartFile file = createExcel(
                new String[]{"Mã phòng", "Sức chứa", "Loại phòng"},
                new Object[]{"D401", 30, "Phòng không xác định"});

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> roomService.importRoomsExcel(file));

        // SỬA: kiểm tra theo ErrorDetail thay vì chuỗi message
        List<ErrorDetail> errors = errorsOf(exception);
        assertAll(
                () -> assertEquals(1, errors.size()),
                () -> assertEquals(2, errors.get(0).getRow()),
                () -> assertEquals("roomType", errors.get(0).getField()),
                () -> assertEquals("Phòng không xác định", errors.get(0).getRejectedValue()));
        verify(roomRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("Import Excel báo đủ lỗi và không lưu nếu có dòng sai")
    void importRoomsExcel_InvalidRowsReportsErrorsWithoutSaving() throws IOException {
        MockMultipartFile file = createExcel(
                new String[]{"Mã phòng", "Sức chứa", "Loại phòng"},
                new Object[]{"B202", 0, "COMPUTER_ROOM"},
                new Object[]{"C303", 25, "UNKNOWN"});

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> roomService.importRoomsExcel(file));

        // SỬA: kiểm tra theo ErrorDetail thay vì chuỗi message
        List<ErrorDetail> errors = errorsOf(exception);
        assertAll(
                () -> assertEquals(400, exception.getCode()),
                () -> assertEquals(2, errors.size()),
                () -> assertEquals(2, errors.get(0).getRow()),
                () -> assertEquals("capacity", errors.get(0).getField()),
                () -> assertEquals(3, errors.get(1).getRow()),
                () -> assertEquals("roomType", errors.get(1).getField()));
        verify(roomRepository, never()).saveAll(anyList());
    }

    @Test
    @DisplayName("Import Excel báo lỗi tầng không phải số nguyên thay vì NPE")
    void importRoomsExcel_InvalidFloor_ReportsValidationError() throws IOException {
        MockMultipartFile file = createExcel(
                new String[]{"Mã phòng", "Sức chứa", "Loại phòng", "Tòa nhà", "Tầng"},
                new Object[]{"D402", 40, "STANDARD", "A", "Tầng hai"});
        when(roomRepository.existsByRoomCode("D402")).thenReturn(false);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> roomService.importRoomsExcel(file));

        // SỬA: kiểm tra theo ErrorDetail thay vì chuỗi message
        ErrorDetail error = errorsOf(exception).get(0);
        assertAll(
                () -> assertEquals("floor", error.getField()),
                () -> assertEquals("Tầng hai", error.getRejectedValue()),
                () -> assertEquals("phải là số nguyên", error.getReason()));
        verify(roomRepository, never()).saveAll(anyList());
    }

    @Test
    void importRejectsNonPositiveFloorWithoutSavingOtherwiseValidRows() throws IOException {
        MockMultipartFile file = createExcel(
                new String[]{"Mã phòng", "Sức chứa", "Loại phòng", "Tòa nhà", "Tầng"},
                new Object[]{"A101",40,"STANDARD","A",1},
                new Object[]{"A102",40,"STANDARD","A",0},
                new Object[]{"A103",40,"STANDARD","A",-1});
        var exception = assertThrows(BusinessException.class, () -> roomService.importRoomsExcel(file));
        List<ErrorDetail> errors = errorsOf(exception);
        assertEquals(2, errors.size());
        assertTrue(errors.stream().allMatch(error -> "floor".equals(error.getField())));
        assertEquals(List.of(3,4),errors.stream().map(ErrorDetail::getRow).toList());
        verify(roomRepository, never()).saveAll(anyList());
    }

    @Test
    void roomValidatorRejectsNonPositiveFloorButKeepsOptionalDefault() {
        RoomValidator validator = new RoomValidator();
        RoomDTO dto=RoomDTO.builder().roomCode("A101").capacity(40).floor(0).build();
        assertThrows(BusinessException.class, () -> validator.validateRoomCapacity(dto));
        dto.setFloor(-1);
        assertThrows(BusinessException.class, () -> validator.validateRoomCapacity(dto));
        dto.setFloor(1);
        assertDoesNotThrow(() -> validator.validateRoomCapacity(dto));
        dto.setFloor(null);
        assertDoesNotThrow(() -> validator.validateRoomCapacity(dto));
    }

    @Test
    @DisplayName("Kiểm tra RoomValidator chặn phòng có sức chứa <= 0")
    void testRoomValidator_InvalidCapacity_ThrowsException() {
        RoomValidator validator = new RoomValidator();
        RoomDTO dto = RoomDTO.builder()
                .roomCode("A101")
                .capacity(0)
                .build();

        assertThrows(BusinessException.class, () -> validator.validateRoomCapacity(dto));
    }

    @Test
    @DisplayName("RoomValidator chặn mã phòng trống")
    void testRoomValidator_BlankRoomCode_ThrowsException() {
        RoomValidator validator = new RoomValidator();
        RoomDTO dto = RoomDTO.builder()
                .roomCode(" ")
                .capacity(50)
                .build();

        assertThrows(BusinessException.class, () -> validator.validateRoomCapacity(dto));
    }

    @Test
    @DisplayName("RoomValidator chặn mã phòng vượt quá 50 ký tự")
    void testRoomValidator_TooLongRoomCode_ThrowsException() {
        RoomValidator validator = new RoomValidator();
        RoomDTO dto = RoomDTO.builder()
                .roomCode("R".repeat(51))
                .capacity(50)
                .build();

        assertThrows(BusinessException.class, () -> validator.validateRoomCapacity(dto));
    }

    // ===== MỚI: BUG-24 - kiểm tra roomCode trước capacity =====
    @Test
    @DisplayName("RoomValidator kiểm tra mã phòng trước sức chứa, không in 'null'")
    void testRoomValidator_NullRoomCodeAndZeroCapacity_ReportsRoomCodeFirst() {
        RoomValidator validator = new RoomValidator();
        RoomDTO dto = RoomDTO.builder()
                .capacity(0)
                .build();

        BusinessException exception = assertThrows(BusinessException.class,
                () -> validator.validateRoomCapacity(dto));

        assertEquals("Mã phòng thi không được để trống", exception.getMessage());
        assertFalse(exception.getMessage().contains("null"));
    }

    private MockMultipartFile createExcel(String[] headers, Object[]... dataRows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Phòng thi");
            Row header = sheet.createRow(0);
            for (int column = 0; column < headers.length; column++) {
                header.createCell(column).setCellValue(headers[column]);
            }
            for (int rowIndex = 0; rowIndex < dataRows.length; rowIndex++) {
                Row row = sheet.createRow(rowIndex + 1);
                for (int column = 0; column < dataRows[rowIndex].length; column++) {
                    Object value = dataRows[rowIndex][column];
                    if (value instanceof Number number) {
                        row.createCell(column).setCellValue(number.doubleValue());
                    } else {
                        row.createCell(column).setCellValue(value.toString());
                    }
                }
            }
            workbook.write(output);
            return new MockMultipartFile("file", "rooms.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    output.toByteArray());
        }
    }

    @SuppressWarnings("unchecked")
    private List<ErrorDetail> errorsOf(BusinessException e) {
        return (List<ErrorDetail>) e.getErrors();
    }
}
