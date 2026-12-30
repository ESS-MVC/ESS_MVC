package com.ess.modules.student.service;

import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.room.service.CatalogIdentityGuard;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.impl.SubjectServiceImpl;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-50] SubjectServiceImpl Enterprise Unit Tests")
class SubjectServiceImplTest {

    @Test
    void keywordSearchBindsLiteralWildcardsBeforePaging() {
        var pageable = org.springframework.data.domain.PageRequest.of(2, 20, Sort.by("subjectCode").ascending());
        when(subjectRepository.searchWithKeyword("CNTT", "ESSAY", "%A!!!%!_B'%", pageable))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(), pageable, 41));
        var result = subjectService.searchSubjectsPaged(" CNTT ", " ESSAY ", " A!%_B' ", 2, 20);
        assertThat(result.getTotalElements()).isEqualTo(41);
        assertThat(result.getTotalPages()).isEqualTo(3);
        verify(subjectRepository).searchWithKeyword("CNTT", "ESSAY", "%A!!!%!_B'%", pageable);
        verify(subjectRepository, never()).findAll();
    }


    @Mock
    private SubjectRepository subjectRepository;
    @Mock 
    private RoomRepository roomRepository;
    @Mock
    private StudentRegistrationRepository registrationRepository;
    @Mock
    private CatalogIdentityGuard catalogIdentityGuard;

    @InjectMocks
    private SubjectServiceImpl subjectService;

    @Test
    void identityGuardRejectsReferencedRenameBeforeAnySubjectChanges() {
        var subject=Subject.builder().id(71L).subjectCode("OLD").subjectName("Old name").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(90).build();
        var dto=SubjectDTO.builder().subjectCode("NEW").subjectName("New name").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(90).expectedStudents(30).build();
        when(subjectRepository.findByIdForUpdate(71L)).thenReturn(Optional.of(subject));
        org.mockito.Mockito.doThrow(new BusinessException(409,"referenced"))
                .when(catalogIdentityGuard).requireSubjectCodeChangeAllowed(71L,"OLD","NEW");
        assertThatThrownBy(() -> subjectService.updateSubject(71L,dto))
                .isInstanceOf(BusinessException.class).extracting(ex -> ((BusinessException) ex).getCode()).isEqualTo(409);
        assertThat(subject.getSubjectCode()).isEqualTo("OLD");
        assertThat(subject.getSubjectName()).isEqualTo("Old name");
        verify(subjectRepository,never()).save(any());
    }

    @Test
    void unreferencedRenameAndDeleteStillReachExistingRepositoryOperations() {
        var subject=Subject.builder().id(71L).subjectCode("OLD").subjectName("Old name").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(90).build();
        var dto=SubjectDTO.builder().subjectCode("NEW").subjectName("New name").faculty("CNTT")
                .examFormat("ESSAY").specialRoomRequirement("NONE").defaultDuration(90).expectedStudents(30).build();
        when(subjectRepository.findByIdForUpdate(71L)).thenReturn(Optional.of(subject));
        when(subjectRepository.save(any(Subject.class))).thenAnswer(inv -> inv.getArgument(0));
        assertThat(subjectService.updateSubject(71L,dto).getSubjectCode()).isEqualTo("NEW");
        verify(catalogIdentityGuard).requireSubjectCodeChangeAllowed(71L,"OLD","NEW");
        when(subjectRepository.findById(71L)).thenReturn(Optional.of(subject));
        subjectService.deleteSubject(71L);
        verify(catalogIdentityGuard).requireSubjectDeleteAllowed(71L,"NEW");
        verify(subjectRepository).delete(subject);
    }

    @Test
    void referencedDeleteReturnsConflictWithoutDeletion() {
        var subject=Subject.builder().id(71L).subjectCode("OLD").subjectName("Môn").build();
        when(subjectRepository.findById(71L)).thenReturn(Optional.of(subject));
        org.mockito.Mockito.doThrow(new BusinessException(409,"referenced"))
                .when(catalogIdentityGuard).requireSubjectDeleteAllowed(71L,"OLD");
        assertThatThrownBy(() -> subjectService.deleteSubject(71L))
                .isInstanceOf(BusinessException.class).extracting(ex -> ((BusinessException) ex).getCode()).isEqualTo(409);
        verify(subjectRepository,never()).delete(any());
    }

    private MockMultipartFile buildExcel(List<String> headers, List<List<String>> rows) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("MonHoc");
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                headerRow.createCell(i).setCellValue(headers.get(i));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> vals = rows.get(r);
                for (int c = 0; c < vals.size(); c++) {
                    row.createCell(c).setCellValue(vals.get(c));
                }
            }
            workbook.write(out);
            return new MockMultipartFile(
                    "file",
                    "subjects.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray()
            );
        }
    }

    @Test
    void departmentOmissionRetainsLockedValueAndExplicitNullClears() throws Exception {
        var subject = Subject.builder().id(33L).subjectCode("P33").subjectName("Môn thi")
                .faculty("CNTT").responsibleDepartmentId(9007199254740993L).build();
        when(subjectRepository.findByIdForUpdate(33L)).thenReturn(Optional.of(subject));
        when(subjectRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        var dto = SubjectDTO.builder().subjectCode("P33").subjectName("Môn thi sửa đổi").faculty("CNTT")
                .examFormat("ORAL").specialRoomRequirement("LAB").defaultDuration(90).build();

        assertThat(subjectService.updateSubject(33L, dto).getResponsibleDepartmentId())
                .isEqualTo(9007199254740993L);
        dto.readResponsibleDepartmentId(com.fasterxml.jackson.databind.node.NullNode.getInstance());
        assertThat(subjectService.updateSubject(33L, dto).getResponsibleDepartmentId()).isNull();
    }

    @Test
    void extendedExcelRejectsFractionalRawCellEvenWhenExcelDisplaysAnInteger() throws IOException {
        MockMultipartFile template = buildExcel(SubjectServiceImpl.EXTENDED_HEADERS,
                List.of(List.of("NEW33", "Demo", "CNTT", "ORAL", "LAB", "90", "10", "false", "71001")));
        try (Workbook workbook = new XSSFWorkbook(template.getInputStream());
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            var cell = workbook.getSheetAt(0).getRow(1).getCell(8);
            cell.setCellValue(71001.4);
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat("0"));
            cell.setCellStyle(style);
            workbook.write(bytes);
            var file = new MockMultipartFile("file", "fraction.xlsx", template.getContentType(), bytes.toByteArray());
            var result = subjectService.importSubjectsFromExcel(file);
            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getErrors()).singleElement().satisfies(error -> {
                assertThat(error.getRow()).isEqualTo(2);
                assertThat(error.getField()).isEqualTo("responsibleDepartmentId");
            });
            verify(subjectRepository, never()).saveAll(anyList());
        }
    }

    @Test
    void extendedExcelIngestsExactBigintTextAndOldTemplateRemainsEightColumns() throws IOException {
        when(subjectRepository.saveAll(anyList())).thenAnswer(call -> call.getArgument(0));
        var x = buildExcel(SubjectServiceImpl.EXTENDED_HEADERS,
                List.of(List.of("NEW33", "Demo", "CNTT", "ORAL", "LAB", "90", "10", "false", "9223372036854775807")));
        assertThat(subjectService.importSubjectsFromExcel(x).getImportedRows()).isEqualTo(1);
        verify(subjectRepository).saveAll(org.mockito.ArgumentMatchers.argThat(rows ->
                rows.iterator().next().getResponsibleDepartmentId().equals(Long.MAX_VALUE)));

        try (Workbook oldFormat = new XSSFWorkbook(new ByteArrayInputStream(subjectService.generateImportTemplate()));
             Workbook extended = new XSSFWorkbook(new ByteArrayInputStream(subjectService.generateImportTemplate(true)))) {
            assertThat(oldFormat.getSheetAt(0).getRow(0).getPhysicalNumberOfCells()).isEqualTo(8);
            assertThat(extended.getSheetAt(0).getRow(0).getCell(8).getStringCellValue())
                    .isEqualTo(SubjectServiceImpl.COL_RESPONSIBLE_DEPARTMENT);
        }
    }

    @Test
    void drawingExcelExportPreservesHistoryButNewImportRejectsDrawing() throws IOException {
        var exam = Subject.builder().id(21L).subjectCode("VE101").subjectName("Vẽ kỹ thuật")
                .faculty("Kiến trúc").examFormat("ESSAY").specialRoomRequirement("DRAWING")
                .defaultDuration(75).expectedStudents(22).build();
        when(subjectRepository.search(any(), any(), any())).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(exam)));

        byte[] bytes = subjectService.exportSubjectsExcel("Kiến trúc", "ESSAY");
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes)); var out = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(4).getStringCellValue()).isEqualTo("Yêu cầu phòng");
            assertThat(sheet.getRow(1).getCell(4).getStringCellValue()).isEqualTo("DRAWING");
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("75");
            sheet.getRow(1).getCell(0).setCellValue("VE102");
            sheet.getRow(1).getCell(5).setCellValue("90");
            workbook.write(out);
            var result = subjectService.importSubjectsFromExcel(new MockMultipartFile(
                    "file", "subject-drawing.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray()));
            assertThat(result.getFailedRows()).isEqualTo(1);
            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getErrors()).singleElement().satisfies(error ->
                    assertThat(error.getField()).isEqualTo("specialRoomRequirement"));
        }
        verify(subjectRepository, never()).saveAll(anyList());
    }

    @Test
    void campusExcelRejectsWrongRoomForPracticalAndOralAtomically() throws IOException {
        var excel = buildExcel(SubjectServiceImpl.REQUIRED_HEADERS, List.of(
                List.of("CAMP-A", "TH", "CNTT", "computer_practice", "COMPUTER_ROOM", "60", "40", "false"),
                List.of("CAMP-B", "VD", "CNTT", " oral ", "NONE", "60", "40", "false"),
                List.of("CAMP-C", "TH", "CNTT", "COMPUTER_PRACTICE", "LAB", "60", "40", "false")));
        var result = subjectService.importCampusSubjectsFromExcel(excel);
        assertThat(result.getFailedRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isZero();
        verify(subjectRepository, never()).saveAll(anyList());
    }

    @Test
    void campusExcelAcceptsLabWithWrittenFormats() throws IOException {
        var excel = buildExcel(SubjectServiceImpl.REQUIRED_HEADERS, List.of(
                List.of("CAMP-A", "TH", "CNTT", "computer_practice", "LAB", "60", "40", "false"),
                List.of("CAMP-B", "VD", "CNTT", "ORAL", "LAB", "60", "40", "false"),
                List.of("CAMP-C", "TN", "CNTT", "MULTIPLE_CHOICE", "NONE", "60", "40", "false"),
                List.of("CAMP-D", "TL", "CNTT", "ESSAY", "NONE", "60", "40", "false")));
        when(subjectRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        var result = subjectService.importCampusSubjectsFromExcel(excel);
        assertThat(result.getFailedRows()).isZero();
        assertThat(result.getImportedRows()).isEqualTo(4);
        verify(subjectRepository).saveAll(anyList());
    }

    @Test
    void contradictoryDrawingRequirementIsRejectedByApiAndExcel() throws IOException {
        var input = SubjectDTO.builder().subjectCode("VE-BAD").subjectName("Môn nhập sai")
                .faculty("Kiến trúc").examFormat("COMPUTER_PRACTICE").specialRoomRequirement("DRAWING")
                .defaultDuration(90).expectedStudents(22).build();
        assertThatThrownBy(() -> subjectService.createSubject(input))
                .isInstanceOf(BusinessException.class).hasMessageContaining("DRAWING");
        var excel = buildExcel(SubjectServiceImpl.REQUIRED_HEADERS, List.of(List.of(
                "VE-BAD", "Môn nhập sai", "Kiến trúc", "COMPUTER_PRACTICE", "Phòng vẽ", "90", "22", "Không")));
        var result = subjectService.importSubjectsFromExcel(excel);
        assertThat(result.getFailedRows()).isEqualTo(1);
        assertThat(result.getErrors().getFirst().getReason()).contains("DRAWING");
        verify(subjectRepository, never()).save(any());
        verify(subjectRepository, never()).saveAll(anyList());
    }

    private void warningScope() {
        when(registrationRepository.findResourceWarningScopes()).thenReturn(List.<Object[]>of(
                new Object[]{101L, "KY1", "DRAFT"}, new Object[]{102L, "KY1", "PUBLISHED"},
                new Object[]{201L, "KY2", "PUBLISHED"}));
    }

    private void actualCounts(Object[]... rows) {
        when(registrationRepository.countRegistrationsBySubjectIdsInSchedule(anyList(),
                org.mockito.ArgumentMatchers.eq("KY1"), org.mockito.ArgumentMatchers.eq(101L)))
                .thenReturn(List.of(rows));
    }

    @Test
    void warningRequiresExactScopeAndDoesNotFallBack() {
        warningScope();
        assertThatThrownBy(() -> subjectService.checkSpecialRoomShortages(null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> subjectService.checkSpecialRoomShortages("KY1", 201L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> subjectService.checkSpecialRoomShortages("KY1", 999L)).isInstanceOf(BusinessException.class);
        verify(subjectRepository, never()).findAll(any(Sort.class));
        verify(registrationRepository, never()).countRegistrationsBySubjectIdsInSchedule(anyList(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"0,0,false","10,0,false","11,1,true"})
    void actualRosterOverridesExpectedAndUsesOnlySelectedDraft(int actual, int shortage, boolean warns) {
        warningScope();
        var subject = Subject.builder().id(7L).subjectCode("S").subjectName("Spec")
                .specialRoomRequirement("LAB").expectedStudents(1000).build();
        when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(subject));
        actualCounts(new Object[]{7L, (long) actual});
        when(roomRepository.sumActiveCapacityByRoomTypes(List.of("LAB"))).thenReturn(10L);
        var row = subjectService.checkSpecialRoomShortages("KY1", 101L).getFirst();
        assertThat(row.getExpectedStudents()).isEqualTo(1000);
        assertThat(row.getActualStudents()).isEqualTo(actual);
        assertThat(row.getShortage()).isEqualTo(shortage);
        assertThat(row.isWarning()).isEqualTo(warns);
        verify(registrationRepository).countRegistrationsBySubjectIdsInSchedule(List.of(7L), "KY1", 101L);
    }

    @Test
    void expectedAloneNeverCreatesActualShortage() {
        warningScope();
        var subject = Subject.builder().id(7L).subjectCode("S").subjectName("Spec")
                .specialRoomRequirement("LAB").expectedStudents(1000).build();
        when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(subject));
        actualCounts();
        when(roomRepository.sumActiveCapacityByRoomTypes(List.of("LAB"))).thenReturn(10L);
        var row = subjectService.checkSpecialRoomShortages("KY1", 101L).getFirst();
        assertThat(row.getExpectedStudents()).isEqualTo(1000);
        assertThat(row.getActualStudents()).isNull();
        assertThat(row.getShortage()).isNull();
        assertThat(row.isWarning()).isFalse();
    }

    @Test
    void drawingResourceWarningReportsConflictDespiteLegacyRoomCapacity() {
        var exam = Subject.builder().id(21L).subjectCode("VE101").subjectName("Vẽ kỹ thuật").faculty("Kiến trúc")
                .examFormat("ESSAY").specialRoomRequirement("DRAWING").expectedStudents(22).build();
        when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(exam));
        warningScope();
        actualCounts(new Object[]{21L, 22L});
        var warning = subjectService.checkSpecialRoomShortages("KY1", 101L);
        assertThat(warning).hasSize(1);
        assertThat(warning.getFirst().getRequiredType()).isEqualTo("CONFLICTING");
        assertThat(warning.getFirst().getAvailableCapacity()).isZero();
        assertThat(warning.getFirst().getShortage()).isEqualTo(22);
        verify(roomRepository, never()).sumActiveCapacityByRoomTypes(anyList());
    }

    @Nested
    @DisplayName("CRUD Operations & Business Rules")
    class CrudTests {

        @Test
        @DisplayName("getAllSubjects_ShouldReturnSortedDTOsWithDefaultFallbacks")
        void getAllSubjects_ShouldReturnSortedDTOsWithDefaultFallbacks() {
            Subject s = Subject.builder()
                    .id(1L)
                    .subjectCode("IT101")
                    .subjectName("Nhập môn CNTT")
                    .faculty(null)
                    .examFormat(null)
                    .specialRoomRequirement(null)
                    .defaultDuration(90)
                    .expectedStudents(100)
                    .isGeneral(true)
                    .build();
            when(subjectRepository.findAll(Sort.by("subjectCode").ascending())).thenReturn(List.of(s));

            List<SubjectDTO> list = subjectService.getAllSubjects();

            assertThat(list).hasSize(1);
            assertThat(list.get(0).getFaculty()).isEqualTo("Chung");
            assertThat(list.get(0).getExamFormat()).isEqualTo("THEORY");
            assertThat(list.get(0).getSpecialRoomRequirement()).isEqualTo("NONE");
            assertThat(list.get(0).isGeneral()).isTrue();
        }

        @Test
        @DisplayName("createSubject_WhenValid_ShouldNormalizeCodeAndSave")
        void createSubject_WhenValid_ShouldNormalizeCodeAndSave() {
            SubjectDTO input = SubjectDTO.builder()
                    .subjectCode(" it202 ")
                    .subjectName(" Hệ điều hành ")
                    .faculty(" CNTT ")
                    .examFormat("Thực hành máy tính")
                    .specialRoomRequirement("Phòng thực hành (Lab)")
                    .defaultDuration(60)
                    .expectedStudents(80)
                    .isGeneral(false)
                    .build();
            when(subjectRepository.findBySubjectCode("IT202")).thenReturn(Optional.empty());
            when(subjectRepository.save(any(Subject.class))).thenAnswer(inv -> {
                Subject saved = inv.getArgument(0);
                saved.setId(10L);
                return saved;
            });

            SubjectDTO result = subjectService.createSubject(input);

            assertThat(result.getId()).isEqualTo(10L);
            assertThat(result.getSubjectCode()).isEqualTo("IT202");
            assertThat(result.getExamFormat()).isEqualTo("COMPUTER_PRACTICE");
            assertThat(result.getSpecialRoomRequirement()).isEqualTo("LAB");
        }

        @Test
        @DisplayName("createSubject_WhenCodeAlreadyExists_ShouldThrowBusinessException")
        void createSubject_WhenCodeAlreadyExists_ShouldThrowBusinessException() {
            SubjectDTO input = SubjectDTO.builder()
                    .subjectCode("IT101")
                    .subjectName("Trùng")
                    .faculty("CNTT")
                    .examFormat("THEORY")
                    .specialRoomRequirement("NONE")
                    .defaultDuration(90)
                    .build();
            when(subjectRepository.findBySubjectCode("IT101"))
                    .thenReturn(Optional.of(Subject.builder().id(1L).subjectCode("IT101").build()));

            assertThatThrownBy(() -> subjectService.createSubject(input))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("đã tồn tại")
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(409);
            verify(subjectRepository, never()).save(any());
        }

        @Test
        @DisplayName("updateSubject_WhenUpdatingSelfCode_ShouldSucceed; WhenConflictingWithOtherId_ShouldThrow")
        void updateSubject_WhenUpdatingSelfCodeOrConflicting_ShouldHandleProperly() {
            Subject existing = Subject.builder().id(1L).subjectCode("IT101").subjectName("Cũ").build();
            Subject other = Subject.builder().id(2L).subjectCode("IT102").subjectName("Khác").build();
            SubjectDTO dtoSame = SubjectDTO.builder()
                    .subjectCode("IT101")
                    .subjectName("Mới")
                    .faculty("CNTT")
                    .examFormat("ORAL")
                    .specialRoomRequirement("LAB")
                    .defaultDuration(60)
                    .expectedStudents(50)
                    .build();

            when(subjectRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(existing));
            when(subjectRepository.findBySubjectCode("IT101")).thenReturn(Optional.of(existing));
            when(subjectRepository.save(any(Subject.class))).thenAnswer(inv -> inv.getArgument(0));

            SubjectDTO updated = subjectService.updateSubject(1L, dtoSame);
            assertThat(updated.getSubjectName()).isEqualTo("Mới");
            assertThat(updated.getExamFormat()).isEqualTo("ORAL");

            SubjectDTO dtoConflict = SubjectDTO.builder()
                    .subjectCode("IT102")
                    .subjectName("Trùng mã môn khác")
                    .faculty("CNTT")
                    .examFormat("THEORY")
                    .specialRoomRequirement("NONE")
                    .defaultDuration(90)
                    .build();
            when(subjectRepository.findBySubjectCode("IT102")).thenReturn(Optional.of(other));

            assertThatThrownBy(() -> subjectService.updateSubject(1L, dtoConflict))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("đã tồn tại")
                    .extracting(ex -> ((BusinessException) ex).getCode())
                    .isEqualTo(409);
        }

        @Test
        @DisplayName("deleteSubject_WhenNotFound_ShouldThrowResourceNotFoundException")
        void deleteSubject_WhenNotFound_ShouldThrowResourceNotFoundException() {
            when(subjectRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> subjectService.deleteSubject(999L))
                    .isInstanceOf(ResourceNotFoundException.class);
            verify(subjectRepository, never()).delete(any());
        }
    }

    @Nested
    @DisplayName("Strict Excel Import & Boundary Validation")
    class ExcelImportTests {

        @Test
        @DisplayName("importSubjectsFromExcel_WhenValidWithEnumAndVietnameseLabels_ShouldSaveAll")
        void importSubjectsFromExcel_WhenValidWithEnumAndVietnameseLabels_ShouldSaveAll() throws IOException {
            MockMultipartFile file = buildExcel(
                    SubjectServiceImpl.REQUIRED_HEADERS,
                    List.of(
                            List.of("IT3011", "Cấu trúc dữ liệu", "CNTT", "MULTIPLE_CHOICE", "NONE", "60", "0", "Không"),
                            List.of("IT3022", "Thực hành Java", "CNTT", "Thực hành máy tính", "Phòng thực hành (Lab)", "60", "80", "Có"),
                            List.of("IT3033", "Vấn đáp mạng", "CNTT", "Vấn đáp", "Phòng thực hành (Lab)", "120", "40", "true"),
                            List.of("IT3044", "Tự luận toán", "Toán", "Tự luận", "Phòng máy tính", "90", "120", "0")
                    )
            );
            when(subjectRepository.findAll()).thenReturn(List.of());
            when(subjectRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

            ExcelImportResultDTO result = subjectService.importSubjectsFromExcel(file);

            assertThat(result.getTotalRows()).isEqualTo(4);
            assertThat(result.getImportedRows()).isEqualTo(4);
            assertThat(result.getFailedRows()).isZero();
            verify(subjectRepository).saveAll(anyList());
        }

        @Test
        @DisplayName("importSubjectsFromExcel_WhenExtraColumnPresent_ShouldThrowBusinessException")
        void importSubjectsFromExcel_WhenExtraColumnPresent_ShouldThrowBusinessException() throws IOException {
            MockMultipartFile file = buildExcel(
                    List.of("Mã môn học", "Tên môn học", "Khoa quản lý", "Hình thức thi", "Yêu cầu phòng",
                            "Thời lượng (phút)", "Sĩ số dự kiến", "Môn đại cương", "Cột thừa"),
                    List.of(List.of("IT3011", "CTDL", "CNTT", "MULTIPLE_CHOICE", "NONE", "90", "120", "Không", "x"))
            );
            when(subjectRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> subjectService.importSubjectsFromExcel(file))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("cột thừa");
            verify(subjectRepository, never()).saveAll(any());
        }

        @Test
        @DisplayName("importSubjectsFromExcel_WhenDuplicateInDbOrFile_ShouldRejectAllWithoutSaving")
        void importSubjectsFromExcel_WhenDuplicateInDbOrFile_ShouldRejectAllWithoutSaving() throws IOException {
            Subject existing = Subject.builder().subjectCode("IT3011").subjectName("CTDL").build();
            MockMultipartFile file = buildExcel(
                    SubjectServiceImpl.REQUIRED_HEADERS,
                    List.of(
                            List.of("it3011", "Trùng DB", "CNTT", "MULTIPLE_CHOICE", "NONE", "90", "100", "Không"),
                            List.of("IT4001", "Hợp lệ", "CNTT", "MULTIPLE_CHOICE", "NONE", "90", "100", "Không"),
                            List.of("IT4001", "Trùng file", "CNTT", "MULTIPLE_CHOICE", "NONE", "90", "100", "Không")
                    )
            );
            when(subjectRepository.findAll()).thenReturn(List.of(existing));

            ExcelImportResultDTO result = subjectService.importSubjectsFromExcel(file);

            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getFailedRows()).isEqualTo(2);
            assertThat(result.getErrors()).hasSize(2);
            verify(subjectRepository, never()).saveAll(any());
        }

        @ParameterizedTest
        @CsvSource({
                "14, -1, BAD_FORMAT, BAD_ROOM, MAYBE",
                "abc, xyz, '', '', ''"
        })
        @DisplayName("importSubjectsFromExcel_WhenBoundaryAndEnumValuesInvalid_ShouldCollectAllRowErrors")
        void importSubjectsFromExcel_WhenBoundaryAndEnumValuesInvalid_ShouldCollectAllRowErrors(
                String duration, String expected, String format, String room, String isGen) throws IOException {
            MockMultipartFile file = buildExcel(
                    SubjectServiceImpl.REQUIRED_HEADERS,
                    List.of(List.of("", "", "", format, room, duration, expected, isGen))
            );
            when(subjectRepository.findAll()).thenReturn(List.of());

            ExcelImportResultDTO result = subjectService.importSubjectsFromExcel(file);

            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getFailedRows()).isEqualTo(1);
            assertThat(result.getErrors())
                    .extracting("field")
                    .contains("subjectCode", "subjectName", "faculty", "examFormat",
                            "specialRoomRequirement", "defaultDuration", "expectedStudents", "isGeneral");
            verify(subjectRepository, never()).saveAll(any());
        }

        @Test
        @DisplayName("importSubjectsFromExcel_WhenCorruptedBytes_ShouldThrowBusinessException")
        void importSubjectsFromExcel_WhenCorruptedBytes_ShouldThrowBusinessException() {
            MockMultipartFile broken = new MockMultipartFile(
                    "file", "broken.xlsx", "application/octet-stream",
                    "corrupted".getBytes(StandardCharsets.UTF_8));
            when(subjectRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> subjectService.importSubjectsFromExcel(broken))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Không thể đọc file Excel");
        }

        @Test
        @DisplayName("generateImportTemplate_ShouldProduceExact8RequiredHeaders")
        void generateImportTemplate_ShouldProduceExact8RequiredHeaders() throws IOException {
            byte[] bytes = subjectService.generateImportTemplate();

            try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                Row header = wb.getSheetAt(0).getRow(0);
                assertThat(header.getLastCellNum()).isEqualTo((short) 8);
                assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Mã môn học");
                assertThat(header.getCell(7).getStringCellValue()).isEqualTo("Môn đại cương");
            }
        }
    }
        @Nested
    @DisplayName("Exam Format Validation & Resource Shortage Warnings")
    class ExamFormatAndResourceWarningTests {

        @Test
        @DisplayName("createSubject_WhenComputerPracticeWithNoRoom_ShouldThrowBusinessException")
        void createSubject_WhenComputerPracticeWithNoRoom_ShouldThrowBusinessException() {
            SubjectDTO dto = SubjectDTO.builder()
                    .subjectCode("IT301")
                    .subjectName("Lập trình Java")
                    .faculty("CNTT")
                    .examFormat("COMPUTER_PRACTICE")
                    .specialRoomRequirement("NONE")
                    .defaultDuration(90)
                    .expectedStudents(100)
                    .build();
            when(subjectRepository.findBySubjectCode("IT301")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> subjectService.createSubject(dto))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Thực hành máy tính");

            verify(subjectRepository, never()).save(any());
        }

        @Test
        @DisplayName("updateSubject_WhenComputerPracticeWithNoRoom_ShouldThrowBusinessException")
        void updateSubject_WhenComputerPracticeWithNoRoom_ShouldThrowBusinessException() {
            Subject existing = Subject.builder().id(1L).subjectCode("IT301").build();
            SubjectDTO dto = SubjectDTO.builder()
                    .subjectCode("IT301")
                    .subjectName("Lập trình Java")
                    .faculty("CNTT")
                    .examFormat("COMPUTER_PRACTICE")
                    .specialRoomRequirement("NONE")
                    .defaultDuration(90)
                    .expectedStudents(100)
                    .build();
            when(subjectRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(existing));
            when(subjectRepository.findBySubjectCode("IT301")).thenReturn(Optional.of(existing));

            assertThatThrownBy(() -> subjectService.updateSubject(1L, dto))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Thực hành máy tính");

            verify(subjectRepository, never()).save(any());
        }

        @Test
        @DisplayName("importSubjectsFromExcel_WhenComputerPracticeHasNoRoom_ShouldReportRowAndRejectWholeImport")
        void importSubjectsFromExcel_WhenComputerPracticeHasNoRoom_ShouldReportRowAndRejectWholeImport() throws IOException {
            MockMultipartFile file = buildExcel(
                    SubjectServiceImpl.REQUIRED_HEADERS,
                    List.of(
                            List.of("IT301", "Cấu trúc dữ liệu", "CNTT", "MULTIPLE_CHOICE", "NONE", "90", "80", "Không"),
                            List.of("IT302", "Mạng máy tính", "CNTT", "COMPUTER_PRACTICE", "NONE", "90", "80", "Không")
                    )
            );
            when(subjectRepository.findAll()).thenReturn(List.of());

            PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
            TransactionStatus transactionStatus = new SimpleTransactionStatus();
            when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);

            ProxyFactory proxyFactory = new ProxyFactory(subjectService);
            proxyFactory.setInterfaces(SubjectService.class);
            TransactionInterceptor interceptor = new TransactionInterceptor();
            interceptor.setTransactionManager(transactionManager);
            interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
            proxyFactory.addAdvice(interceptor);
            SubjectService transactionalService = (SubjectService) proxyFactory.getProxy();

            ExcelImportResultDTO result = transactionalService.importSubjectsFromExcel(file);

            assertThat(result.getTotalRows()).isEqualTo(2);
            assertThat(result.getFailedRows()).isEqualTo(1);
            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getErrors())
                    .singleElement()
                    .satisfies(error -> {
                        assertThat(error.getRow()).isEqualTo(3);
                        assertThat(error.getField()).isEqualTo("specialRoomRequirement");
                        assertThat(error.getReason()).contains("Thực hành máy tính");
                    });
            assertThat(transactionStatus.isRollbackOnly()).isTrue();
            verify(subjectRepository, never()).saveAll(anyList());
        }

        @Test
        @DisplayName("checkSpecialRoomShortages_ShouldEvaluateLabSpecialRoomAndSkipZeroOrNullOrSufficient")
        void checkSpecialRoomShortages_ShouldEvaluateLabSpecialRoomAndSkipZeroOrNullOrSufficient() {
            Subject labShortage = Subject.builder()
                    .id(1L).subjectCode("IT101").subjectName("Thực hành C")
                    .specialRoomRequirement("LAB").expectedStudents(120).build();
            Subject specialShortage = Subject.builder()
                    .id(2L).subjectCode("AR101").subjectName("Hình họa")
                    .specialRoomRequirement("SPECIAL_ROOM").expectedStudents(200).build();
            Subject computerSufficient = Subject.builder()
                    .id(3L).subjectCode("IT102").subjectName("Tin học")
                    .specialRoomRequirement("COMPUTER_ROOM").expectedStudents(80).build();
            Subject noneRoom = Subject.builder()
                    .id(4L).subjectCode("MA101").subjectName("Giải tích")
                    .specialRoomRequirement("NONE").expectedStudents(300).build();
            Subject nullRoom = Subject.builder()
                    .id(5L).subjectCode("MA102").subjectName("Đại số")
                    .specialRoomRequirement(null).expectedStudents(300).build();
            Subject zeroStudents = Subject.builder()
                    .id(6L).subjectCode("IT103").subjectName("Đồ án")
                    .specialRoomRequirement("LAB").expectedStudents(0).build();

            when(subjectRepository.findAll(any(Sort.class)))
                    .thenReturn(List.of(labShortage, specialShortage, computerSufficient, noneRoom, nullRoom, zeroStudents));
            actualCounts(new Object[]{1L, 120L}, new Object[]{2L, 200L}, new Object[]{3L, 80L});
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("LAB"))).thenReturn(80L);
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(80L);

            warningScope();
            List<SubjectResourceWarningDTO> warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);

            assertThat(warnings).hasSize(4);
            assertThat(warnings.stream().filter(SubjectResourceWarningDTO::isWarning)).hasSize(2);
            assertThat(warnings.get(2).getShortage()).isZero();
            assertThat(warnings.get(3).getActualStudents()).isNull();
            assertThat(warnings.get(3).getShortage()).isNull();
            assertThat(warnings.get(0).getSubjectCode()).isEqualTo("IT101");
            assertThat(warnings.get(0).getShortage()).isEqualTo(40);
            assertThat(warnings.get(1).getSubjectCode()).isEqualTo("AR101");
            assertThat(warnings.get(1).getRequiredType()).isEqualTo("CONFLICTING");
            assertThat(warnings.get(1).getAvailableCapacity()).isZero();
            assertThat(warnings.get(1).getShortage()).isEqualTo(200);
            verify(roomRepository, never()).sumActiveCapacityByRoomTypes(List.of("LAB", "COMPUTER_ROOM", "AUDITORIUM"));
        }

        @Test
        @DisplayName("checkSpecialRoomShortages_WhenNoSpecialSubjects_ShouldReturnEmptyWithoutQueryingRooms")
        void checkSpecialRoomShortages_WhenNoSpecialSubjects_ShouldReturnEmptyWithoutQueryingRooms() {
            Subject normal = Subject.builder()
                    .id(1L).subjectCode("MA101").subjectName("Toán")
                    .specialRoomRequirement("NONE").expectedStudents(100).build();
            when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(normal));

            warningScope();
            List<SubjectResourceWarningDTO> warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);

            assertThat(warnings).isEmpty();
            verify(roomRepository, never()).sumActiveCapacityByRoomTypes(anyList());
        }

        @Test
        @DisplayName("checkSpecialRoomShortages_WhenRoomRepositoryReturnsNull_ShouldTreatCapacityAsZero")
        void checkSpecialRoomShortages_WhenRoomRepositoryReturnsNull_ShouldTreatCapacityAsZero() {
            Subject labSubject = Subject.builder()
                    .id(1L).subjectCode("IT201").subjectName("CSDL")
                    .specialRoomRequirement("COMPUTER_ROOM").expectedStudents(60).build();
            when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(labSubject));
            actualCounts(new Object[]{1L, 60L});
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(null);

            warningScope();
            List<SubjectResourceWarningDTO> warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);

            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0).getAvailableCapacity()).isZero();
            assertThat(warnings.get(0).getShortage()).isEqualTo(60);
        }

        @Test
        @DisplayName("ESS-155: expectedStudents=0 nhưng có đăng ký thực tế thì vẫn cảnh báo thiếu phòng")
        void checkSpecialRoomShortages_WhenExpectedZeroButRegistrationsExist_ShouldWarn() {
            Subject subject = Subject.builder()
                    .id(1L).subjectCode("IT301").subjectName("Mạng máy tính")
                    .specialRoomRequirement("COMPUTER_ROOM").expectedStudents(0).build();
            when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(subject));
            when(registrationRepository.countRegistrationsBySubjectIdsInSchedule(anyList(), org.mockito.ArgumentMatchers.eq("KY1"), org.mockito.ArgumentMatchers.eq(101L)))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, 75L}));
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(50L);

            warningScope();
            List<SubjectResourceWarningDTO> warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);

            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0).getExpectedStudents()).isZero();
            assertThat(warnings.get(0).getActualStudents()).isEqualTo(75);
            assertThat(warnings.get(0).getShortage()).isEqualTo(25);
        }

        @Test
        @DisplayName("ESS-155: đăng ký thực tế đúng bằng sức chứa thì không cảnh báo")
        void checkSpecialRoomShortages_WhenRegistrationsEqualCapacity_ShouldNotWarn() {
            Subject subject = Subject.builder()
                    .id(1L).subjectCode("IT302").subjectName("Hệ điều hành")
                    .specialRoomRequirement("COMPUTER_ROOM").expectedStudents(0).build();
            when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(subject));
            when(registrationRepository.countRegistrationsBySubjectIdsInSchedule(anyList(), org.mockito.ArgumentMatchers.eq("KY1"), org.mockito.ArgumentMatchers.eq(101L)))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, 50L}));
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(50L);

            warningScope();
            var rows = subjectService.checkSpecialRoomShortages("KY1", 101L);
            assertThat(rows).hasSize(1);
            assertThat(rows.getFirst().getShortage()).isZero();
            assertThat(rows.getFirst().isWarning()).isFalse();
        }

        @Test
        @DisplayName("ESS-155: đăng ký thực tế vượt sức chứa thì cảnh báo đủ số thiếu")
        void checkSpecialRoomShortages_WhenRegistrationsExceedCapacity_ShouldWarn() {
            Subject subject = Subject.builder()
                    .id(1L).subjectCode("IT303").subjectName("An toàn thông tin")
                    .specialRoomRequirement("COMPUTER_ROOM").expectedStudents(10).build();
            when(subjectRepository.findAll(any(Sort.class))).thenReturn(List.of(subject));
            when(registrationRepository.countRegistrationsBySubjectIdsInSchedule(anyList(), org.mockito.ArgumentMatchers.eq("KY1"), org.mockito.ArgumentMatchers.eq(101L)))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, 90L}));
            when(roomRepository.sumActiveCapacityByRoomTypes(List.of("COMPUTER_ROOM"))).thenReturn(60L);

            warningScope();
            List<SubjectResourceWarningDTO> warnings = subjectService.checkSpecialRoomShortages("KY1", 101L);

            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0).getExpectedStudents()).isEqualTo(10);
            assertThat(warnings.get(0).getActualStudents()).isEqualTo(90);
            assertThat(warnings.get(0).getShortage()).isEqualTo(30);
        }
    }

    @Test
    void multipleChoiceCanBeCreatedByApiAndImportedByItsVietnameseName() throws IOException {
        when(subjectRepository.findBySubjectCode("SYN-MCQ")).thenReturn(Optional.empty());
        when(subjectRepository.save(any(Subject.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var input = SubjectDTO.builder().subjectCode("SYN-MCQ").subjectName("Thi trắc nghiệm")
                .faculty("Chung").examFormat("MULTIPLE_CHOICE").specialRoomRequirement("NONE")
                .defaultDuration(60).expectedStudents(15).isGeneral(true).build();

        var created = subjectService.createSubject(input);
        assertThat(created.getExamFormat()).isEqualTo("MULTIPLE_CHOICE");
        assertThat(created.isGeneral()).isTrue();

        when(subjectRepository.findAll()).thenReturn(List.of());
        when(subjectRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<Subject> subjects = invocation.getArgument(0);
            assertThat(subjects).hasSize(1);
            assertThat(subjects.getFirst().getExamFormat()).isEqualTo("MULTIPLE_CHOICE");
            assertThat(subjects.getFirst().isGeneral()).isTrue();
            return subjects;
        });
        var excel = buildExcel(SubjectServiceImpl.REQUIRED_HEADERS,
                List.of(List.of("SYN-MCQ-2", "Thi viết", "Chung", "Trắc nghiệm", "NONE", "60", "15", "Có")));
        assertThat(subjectService.importSubjectsFromExcel(excel).getImportedRows()).isEqualTo(1);
        verify(subjectRepository).saveAll(anyList());
    }
}
