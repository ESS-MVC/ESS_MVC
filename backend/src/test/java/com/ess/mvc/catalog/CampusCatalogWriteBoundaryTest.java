package com.ess.mvc.catalog;

import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.room.service.InlineEditServiceImpl;
import com.ess.modules.room.service.CatalogIdentityGuard;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.room.service.RoomValidator;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.impl.SubjectServiceImpl;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CampusCatalogWriteBoundaryTest {
    private final RoomRepository rooms = mock(RoomRepository.class);
    private final SubjectRepository subjects = mock(SubjectRepository.class);
    private final RoomService roomService = new RoomService(rooms, mock(RoomValidator.class));
    private final StudentRegistrationRepository registrations = mock(StudentRegistrationRepository.class);
    private final SubjectServiceImpl subjectService = new SubjectServiceImpl(subjects, rooms,
            registrations, mock(CatalogIdentityGuard.class));

    @Test
    void restRoomCreateRejectsLegacyAndRetainsThreeCampusTypes() {
        for (RoomType forbidden : List.of(RoomType.DRAWING, RoomType.AUDITORIUM)) {
            assertThrows(BusinessException.class, () -> roomService.createRoom(roomDto(forbidden)));
        }
        verify(rooms, never()).save(any());
        when(rooms.save(any())).thenAnswer(call -> call.getArgument(0));
        for (RoomType allowed : List.of(RoomType.LAB, RoomType.STANDARD, RoomType.COMPUTER_ROOM)) {
            assertEquals(allowed, roomService.createRoom(roomDto(allowed)).getRoomType());
        }
        verify(rooms, times(3)).save(any());
    }

    @Test
    void roomRestUpdateAndInlineEditAllowOnlyUnchangedLegacyOrCampusConversion() {
        var old = Room.builder().id(7L).roomCode("R").capacity(40).roomType("DRAWING").isActive(true).build();
        when(rooms.findById(7L)).thenReturn(Optional.of(old));
        when(rooms.save(any())).thenAnswer(call -> call.getArgument(0));
        assertEquals(RoomType.DRAWING, roomService.updateRoom(7L, roomDto(RoomType.DRAWING)).getRoomType());
        assertEquals("DRAWING", old.getRoomType());
        assertThrows(BusinessException.class, () -> roomService.updateRoom(7L, roomDto(RoomType.AUDITORIUM)));
        assertEquals("DRAWING", old.getRoomType());
        var inline = new InlineEditServiceImpl(rooms, subjects, mock(StudentRepository.class),
                mock(InvigilatorRepository.class), mock(CatalogIdentityGuard.class));
        assertFalse(inline.applyInlineEdit(roomTypeEdit("AUDITORIUM")).isValid());
        assertEquals("DRAWING", old.getRoomType());
        assertTrue(inline.applyInlineEdit(roomTypeEdit("LAB")).isValid());
        assertEquals("LAB", old.getRoomType());
        assertFalse(inline.applyInlineEdit(roomTypeEdit("DRAWING")).isValid());
        assertEquals("LAB", old.getRoomType());
        assertThrows(BusinessException.class, () -> roomService.updateRoom(7L, roomDto(RoomType.DRAWING)));
    }

    @Test
    void roomExcelRejectsMixedNewLegacyRowsAtomically() throws IOException {
        var xlsx = excel(List.of("Code", "Capacity", "Type", "Building", "Floor"),
                List.of(List.of("A1","50","LAB","A","1"), List.of("A2","40","AUDITORIUM","A","1")));
        assertThrows(BusinessException.class, () -> roomService.importRoomsExcel(xlsx));
        verify(rooms, never()).saveAll(any());
    }

    @Test
    void subjectRestCreateRejectsLegacyFormatAndRequirementAndWrongPracticalRoom() {
        for (String[] invalid : new String[][] {
                {"THEORY","NONE"}, {"ESSAY","DRAWING"}, {"ESSAY","SPECIAL_ROOM"},
                {"ORAL","COMPUTER_ROOM"}, {"COMPUTER_PRACTICE","NONE"}, {"COMPUTER_PRACTICE","COMPUTER_ROOM"}}) {
            assertThrows(BusinessException.class, () -> subjectService.createSubject(subjectDto(invalid[0], invalid[1])));
        }
        verify(subjects, never()).save(any());
        when(subjects.save(any())).thenAnswer(call -> call.getArgument(0));
        for (String[] allowed : new String[][] {{"ORAL","LAB"}, {"COMPUTER_PRACTICE","LAB"},
                {"ESSAY","NONE"}, {"MULTIPLE_CHOICE","NONE"}}) {
            assertEquals(allowed[0], subjectService.createSubject(subjectDto(allowed[0], allowed[1])).getExamFormat());
        }
    }

    @Test
    void subjectUpdatePreservesLegacyPairButRejectsAnyNewLegacyPair() {
        var old = Subject.builder().id(9L).subjectCode("S").subjectName("old").faculty("CNTT")
                .examFormat("ORAL").specialRoomRequirement("COMPUTER_ROOM").defaultDuration(60).build();
        when(subjects.findByIdForUpdate(9L)).thenReturn(Optional.of(old));
        when(subjects.save(any())).thenAnswer(call -> call.getArgument(0));
        var metadataOnly = subjectDto("ORAL","COMPUTER_ROOM");
        metadataOnly.setSubjectName("updated");
        assertEquals("updated", subjectService.updateSubject(9L, metadataOnly).getSubjectName());
        assertEquals("updated", old.getSubjectName());
        assertEquals("COMPUTER_ROOM", old.getSpecialRoomRequirement());
        assertThrows(BusinessException.class, () -> subjectService.updateSubject(9L, subjectDto("COMPUTER_PRACTICE","COMPUTER_ROOM")));
        assertEquals("ORAL", old.getExamFormat());
        assertEquals("COMPUTER_ROOM", old.getSpecialRoomRequirement());
        assertEquals("LAB", subjectService.updateSubject(9L, subjectDto("ORAL","LAB")).getSpecialRoomRequirement());
        assertEquals("LAB", old.getSpecialRoomRequirement());
        assertThrows(BusinessException.class, () -> subjectService.updateSubject(9L, subjectDto("ORAL","COMPUTER_ROOM")));
    }

    @Test
    void bothSubjectExcelEntrypointsRejectMixedLegacyRowsWithoutSaving() throws IOException {
        var xlsx = excel(SubjectServiceImpl.REQUIRED_HEADERS, List.of(
                List.of("S1","Example","CNTT","ORAL","LAB","60","20","false"),
                List.of("S2","Example","CNTT","ESSAY","DRAWING","60","20","false")));
        var legacyResult = subjectService.importSubjectsFromExcel(xlsx);
        assertEquals(1, legacyResult.getFailedRows());
        assertEquals(0, legacyResult.getImportedRows());
        assertEquals(1, subjectService.importCampusSubjectsFromExcel(xlsx).getFailedRows());
        verify(subjects, never()).saveAll(any());
    }

    @Test
    void capacityWarningsDistinguishExactRoomTypesAndConflictingLegacyEvenWithoutEnrollment() {
        var oral = Subject.builder().id(1L).subjectCode("O").subjectName("Oral").faculty("CNTT")
                .examFormat("ORAL").specialRoomRequirement("NONE").expectedStudents(30).build();
        var computer = Subject.builder().id(2L).subjectCode("Q").subjectName("Quiz").faculty("CNTT")
                .examFormat("MULTIPLE_CHOICE").specialRoomRequirement("COMPUTER_ROOM").expectedStudents(25).build();
        var legacy = Subject.builder().id(3L).subjectCode("X").subjectName("Legacy").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("DRAWING").expectedStudents(0).build();
        when(subjects.findAll(any(org.springframework.data.domain.Sort.class)))
                .thenReturn(List.of(oral, computer, legacy));
        when(rooms.sumActiveCapacityByRoomTypes(List.of("LAB"))).thenReturn(20L);
        when(rooms.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(5L);

        when(registrations.findResourceWarningScopes()).thenReturn(List.<Object[]>of(new Object[]{101L, "KY1", "DRAFT"}));
        when(registrations.countRegistrationsBySubjectIdsInSchedule(List.of(1L, 2L, 3L), "KY1", 101L))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 30L}, new Object[]{2L, 25L}));
        var warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);
        assertEquals(3, warnings.size());
        assertEquals("LAB", warnings.get(0).getRequiredType());
        assertEquals(10, warnings.get(0).getShortage());
        assertEquals("COMPUTER_ROOM", warnings.get(1).getRequiredType());
        assertEquals(20, warnings.get(1).getShortage());
        assertEquals("CONFLICTING", warnings.get(2).getRequiredType());
        assertEquals(0, warnings.get(2).getAvailableCapacity());
        assertNull(warnings.get(2).getShortage());
        assertTrue(warnings.get(2).isWarning());
        verify(rooms, never()).sumActiveCapacityByRoomTypes(List.of("LAB", "COMPUTER_ROOM"));
    }

    private static RoomDTO roomDto(RoomType type) {
        return RoomDTO.builder().roomCode("R").capacity(40).roomType(type).isActive(true).build();
    }

    private static InlineEditDTO roomTypeEdit(String type) {
        return InlineEditDTO.builder().entityType("ROOM").entityId(7L).fieldName("roomType").newValue(type).build();
    }

    private static SubjectDTO subjectDto(String format, String room) {
        return SubjectDTO.builder().subjectCode("S").subjectName("Demo").faculty("CNTT")
                .examFormat(format).specialRoomRequirement(room).defaultDuration(60).expectedStudents(20).build();
    }

    private static MockMultipartFile excel(List<String> headers, List<List<String>> rows) throws IOException {
        try (var workbook = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            var header = sheet.createRow(0);
            for (int c = 0; c < headers.size(); c++) header.createCell(c).setCellValue(headers.get(c));
            for (int r = 0; r < rows.size(); r++) {
                var row = sheet.createRow(r + 1);
                for (int c = 0; c < rows.get(r).size(); c++) row.createCell(c).setCellValue(rows.get(r).get(c));
            }
            workbook.write(bytes);
            return new MockMultipartFile("file", "campus.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes.toByteArray());
        }
    }
}
