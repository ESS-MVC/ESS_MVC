package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.common.util.ExamDurationPolicy;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.room.service.InlineEditServiceImpl;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.student.controller.SubjectController;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.impl.SubjectServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidNullException;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamDurationCatalogBoundaryTest {
    private final RoomRepository rooms = mock(RoomRepository.class);
    private final SubjectRepository subjects = mock(SubjectRepository.class);
    private final SubjectServiceImpl service = new SubjectServiceImpl(subjects, rooms, mock(StudentRegistrationRepository.class));
    private final SubjectController rest = new SubjectController(service);
    private static final List<Integer> INVALID = List.of(59, 75, 105, 121);

    @Test
    void onlyThreeDurationsAcceptedByNewRestSubject() {
        assertEquals(List.of(60, 90, 120), ExamDurationPolicy.options());
        for (int duration : INVALID) {
            assertFalse(ExamDurationPolicy.allowed(duration));
            assertEquals(ExamDurationPolicy.ERROR,
                    assertThrows(BusinessException.class, () -> rest.createSubject(dto(duration))).getMessage());
        }
        assertThrows(BusinessException.class, () -> rest.createSubject(dto(null)));
        verify(subjects, never()).save(any());
        when(subjects.save(any())).thenAnswer(call -> call.getArgument(0));
        for (int duration : ExamDurationPolicy.options()) {
            assertEquals(201, rest.createSubject(dto(duration)).getStatusCode().value());
        }
        verify(subjects, times(3)).save(any());
    }

    @Test
    void omittedUpdateAndUnchangedLegacyPreserveDurationButNewInvalidDurationRejected() {
        var old = Subject.builder().id(9L).subjectCode("S").subjectName("Demo").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(75).expectedStudents(20).build();
        when(subjects.findByIdForUpdate(9L)).thenReturn(Optional.of(old));
        when(subjects.save(any())).thenAnswer(call -> call.getArgument(0));
        assertEquals(200, rest.updateSubject(9L, dto(null)).getStatusCode().value());
        assertEquals(75, old.getDefaultDuration());
        assertEquals(200, rest.updateSubject(9L, dto(75)).getStatusCode().value());
        for (int duration : List.of(59, 105, 121)) {
            assertThrows(BusinessException.class, () -> rest.updateSubject(9L, dto(duration)));
            assertEquals(75, old.getDefaultDuration());
        }
        assertEquals(200, rest.updateSubject(9L, dto(90)).getStatusCode().value());
        assertEquals(90, old.getDefaultDuration());
        assertThrows(BusinessException.class, () -> rest.updateSubject(9L, dto(75)));
        assertEquals(90, old.getDefaultDuration());
    }

    @Test
    void jsonExplicitNullRejectedWhileMissingDurationCanBeRetainedOnUpdate() throws Exception {
        var mapper = new ObjectMapper();
        assertNull(mapper.readValue("{}", SubjectDTO.class).getDefaultDuration());
        assertThrows(InvalidNullException.class,
                () -> mapper.readValue("{\"defaultDuration\":null}", SubjectDTO.class));
    }

    @Test
    void bothExcelEntrypointsRejectMixedDurationsWithoutSavingAndAcceptAllThreeValidValues() throws IOException {
        var mixed = workbook(List.of(60, 59, 75, 105, 121, 90, 120));
        var response = rest.importSubjectsExcel(mixed);
        assertEquals(400, response.getStatusCode().value());
        assertEquals(4, response.getBody().getData().getFailedRows());
        assertEquals(0, response.getBody().getData().getImportedRows());
        var mvcResult = service.importCampusSubjectsFromExcel(mixed);
        assertEquals(4, mvcResult.getFailedRows());
        assertEquals(4, mvcResult.getErrors().size());
        assertTrue(mvcResult.getErrors().stream().allMatch(error -> error.getField().equals("defaultDuration")
                && error.getReason().equals(ExamDurationPolicy.ERROR)));
        verify(subjects, never()).saveAll(any());
        when(subjects.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        assertEquals(3, service.importCampusSubjectsFromExcel(workbook(ExamDurationPolicy.options())).getImportedRows());
        verify(subjects).saveAll(argThat(saved -> {
            var durations = new java.util.ArrayList<Integer>();
            saved.forEach(subject -> durations.add(subject.getDefaultDuration()));
            return durations.equals(ExamDurationPolicy.options());
        }));
    }

    @Test
    void inlineRejectsNewInvalidValuesAndPermitsRepairOfOldDuration() {
        var old = Subject.builder().id(9L).subjectCode("S").subjectName("Demo").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(75).expectedStudents(20).build();
        when(subjects.findById(9L)).thenReturn(Optional.of(old));
        when(subjects.findAll()).thenReturn(List.of(old));
        var inline = new InlineEditServiceImpl(rooms, subjects, mock(StudentRepository.class),
                mock(InvigilatorRepository.class));
        assertTrue(inline.scanMasterData().getIssues().stream().anyMatch(issue -> "defaultDuration".equals(issue.getFieldName())));
        for (int invalid : List.of(59,105,121)) {
            assertFalse(inline.applyInlineEdit(edit(invalid)).isValid());
            assertEquals(75, old.getDefaultDuration());
        }
        verify(subjects, never()).save(any());
        for (int allowed : ExamDurationPolicy.options()) {
            assertTrue(inline.applyInlineEdit(edit(allowed)).isValid());
            assertEquals(allowed, old.getDefaultDuration());
        }
        assertFalse(inline.applyInlineEdit(edit(75)).isValid());
        assertEquals(120, old.getDefaultDuration());
    }

    private static SubjectDTO dto(Integer duration) {
        return SubjectDTO.builder().subjectCode("S").subjectName("Demo").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(duration).expectedStudents(20).build();
    }

    private static InlineEditDTO edit(Integer duration) {
        return InlineEditDTO.builder().entityType("SUBJECT").entityId(9L).fieldName("defaultDuration").newValue(duration).build();
    }

    private static MockMultipartFile workbook(List<Integer> durations) throws IOException {
        try (var wb = new XSSFWorkbook(); var bytes = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet();
            var header = sheet.createRow(0);
            var headers = SubjectServiceImpl.REQUIRED_HEADERS;
            for (int c=0;c<headers.size();c++) header.createCell(c).setCellValue(headers.get(c));
            for (int i=0;i<durations.size();i++) {
                var row = sheet.createRow(i+1);
                var values = List.of("S"+i,"Demo","CNTT","MULTIPLE_CHOICE","NONE",
                        durations.get(i).toString(),"20","false");
                for (int c=0;c<values.size();c++) row.createCell(c).setCellValue(values.get(c));
            }
            wb.write(bytes);
            return new MockMultipartFile("file","duration.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",bytes.toByteArray());
        }
    }
}
