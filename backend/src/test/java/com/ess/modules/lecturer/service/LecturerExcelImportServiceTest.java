package com.ess.modules.lecturer.service;

import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-50] LecturerExcelImportService Enterprise Unit Tests")
class LecturerExcelImportServiceTest {
    @org.junit.jupiter.api.BeforeEach
    void namespaceLockFixture() {
        org.mockito.Mockito.lenient().when(roleRepository.lockAccountIdentifierNamespace())
                .thenReturn(java.util.Optional.of(new com.ess.modules.auth.entity.Role(1L,"ROLE_ADMIN")));
        org.mockito.Mockito.lenient().when(facultyRepository.findAll()).thenReturn(v23Faculties());
    }


    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private FacultyRepository facultyRepository;

    private static List<Faculty> v23Faculties() {
        return List.of(new Faculty(1L,"CNTT","Công nghệ Thông tin"),
                new Faculty(2L,"TOAN","Toán & Thống kê"),
                new Faculty(3L,"KTKT","Kinh tế & Kế toán"),
                new Faculty(4L,"KT","Kỹ thuật"),
                new Faculty(5L,"NN","Ngoại ngữ"));
    }

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private LecturerExcelImportService importService;

    private MockMultipartFile buildExcel(List<String> headers, List<List<String>> rows) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("GiangVien");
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
                    "lecturers.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray()
            );
        }
    }

    @Test
    void approvedExtendedFacultyMustBePresentInLiveCatalogAndMatchHc06() throws IOException {
        var rows = new ArrayList<>(v23Faculties());
        rows.add(new Faculty(6L, "POL", "Lý luận chính trị"));
        rows.add(new Faculty(7L, "PED", "Sư phạm"));
        when(facultyRepository.findAll()).thenReturn(rows);
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByRoleName("ROLE_TEACHER")).thenReturn(Optional.of(new Role(3L, "ROLE_TEACHER")));
        when(userRepository.findByUsername(anyString())).thenAnswer(inv -> Optional.of(
                User.builder().username(inv.getArgument(0)).role(new Role(3L, "ROLE_TEACHER")).build()));
        var file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("GV601", "A", "6", "a@qnu.edu.vn", "", "8"),
                List.of("GV602", "B", "POL", "b@qnu.edu.vn", "", "8"),
                List.of("GV703", "C", "Sư phạm", "c@qnu.edu.vn", "", "8")));

        assertThat(importService.previewLecturersExcel(file).clean()).isTrue();
        assertThat(importService.importLecturersFromExcel(file).getImportedRows()).isEqualTo(3);
        verify(invigilatorRepository).saveAll(org.mockito.ArgumentMatchers.argThat(saved -> {
            var people = new ArrayList<Invigilator>();
            saved.forEach(people::add);
            Subject politics = Subject.builder().subjectName("Triết học").faculty("Lý luận chính trị").build();
            Subject education = Subject.builder().subjectName("Giáo dục").faculty("Sư phạm").build();
            return people.size() == 3 && SubjectPolicy.matchesResponsibleFaculty(politics, people.get(0))
                    && SubjectPolicy.matchesResponsibleFaculty(politics, people.get(1))
                    && SubjectPolicy.matchesResponsibleFaculty(education, people.get(2))
                    && !SubjectPolicy.matchesResponsibleFaculty(politics, people.get(2));
        }));
    }

    @Test
    void unknownLiveFacultyOrContradictoryIdentityDoesNotFallBackToLegacyAlias() throws IOException {
        var rows = new ArrayList<>(v23Faculties());
        rows.add(new Faculty(6000001L, "EXTRA", "Khoa Công nghệ Thông tin")); // exact name collides with old CNTT alias
        rows.add(new Faculty(6L, "WRONG", "Vật lý")); // ID 6 is not the HC-06 Vật lý group
        when(facultyRepository.findAll()).thenReturn(rows);
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        var file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("GV001", "A", "Khoa Công nghệ Thông tin", "a@qnu.edu.vn", "", "8"),
                List.of("GV002", "B", "6000001", "b@qnu.edu.vn", "", "8"),
                List.of("GV003", "C", "WRONG", "c@qnu.edu.vn", "", "8"),
                List.of("GV004", "D", "1", "d@qnu.edu.vn", "", "8")));

        var result = importService.importLecturersFromExcel(file);
        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getFailedRows()).isEqualTo(3);
        assertThat(result.getErrors()).allSatisfy(error -> assertThat(error.getField()).isEqualTo("facultyId"));
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
    }

    @Test
    void applyRevalidatesLiveFacultyAndRejectsMissingOrAmbiguousReferences() throws IOException {
        var file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("GV101", "A", "CNTT", "a@qnu.edu.vn", "", "8"),
                List.of("GV102", "B", "Công nghệ Thông tin", "b@qnu.edu.vn", "", "8"),
                List.of("GV103", "C", "KTKT", "c@qnu.edu.vn", "", "8")));
        var changed = List.of(new Faculty(1L, "CNTT", "Công nghệ Thông tin"),
                new Faculty(6L, "POL", "Cong nghe thong tin"));
        when(facultyRepository.findAll()).thenReturn(v23Faculties(), changed);
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        assertThat(importService.previewLecturersExcel(file).clean()).isTrue();
        var result = importService.importLecturersFromExcel(file);
        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getFailedRows()).isEqualTo(2);
        assertThat(result.getErrors()).allSatisfy(error -> assertThat(error.getField()).isEqualTo("facultyId"));
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
    }

    private static List<String> headersWithDepartment() {
        var headers = new ArrayList<>(LecturerExcelImportService.REQUIRED_HEADERS);
        headers.add(LecturerExcelImportService.COL_DEPARTMENT_ID);
        return headers;
    }

    @Test
    void previewDoesNotProvisionAndKeepsExactBigintColumnEditable() throws IOException {
        var file = buildExcel(headersWithDepartment(), List.of(
                List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8", "9223372036854775807")));
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        var preview = importService.previewLecturersExcel(file);
        assertThat(preview.clean()).isTrue();
        assertThat(preview.totalRows()).isEqualTo(1);
        assertThat(preview.columns()).containsEntry("departmentId", 6);
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
        org.mockito.Mockito.verifyNoInteractions(roleRepository, passwordEncoder);
    }

    @Test
    void applyRevalidatesAgainstNewRoleCollisionAfterCleanPreview() throws IOException {
        var file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8")));
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        var other = User.builder().username("GV101").role(new Role(1L, "ROLE_ADMIN")).build();
        when(userRepository.findByUsername("GV101")).thenReturn(Optional.empty(), Optional.of(other));
        assertThat(importService.previewLecturersExcel(file).clean()).isTrue();
        org.mockito.Mockito.clearInvocations(roleRepository,userRepository);
        var result = importService.importLecturersFromExcel(file);
        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getFailedRows()).isEqualTo(1);
        assertThat(result.getErrors()).singleElement().satisfies(error ->
                assertThat(error.getField()).isEqualTo("teacherCode"));
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
        var ordered=org.mockito.Mockito.inOrder(roleRepository,userRepository);
        ordered.verify(roleRepository).lockAccountIdentifierNamespace();
        ordered.verify(userRepository).findByUsername("GV101");
        verify(roleRepository,never()).save(any(Role.class));
        org.mockito.Mockito.verifyNoMoreInteractions(roleRepository);
        org.mockito.Mockito.verifyNoInteractions(passwordEncoder);
    }

    @Test
    void dbCollationConflictAfterFlushRejectsWholeLecturerImport() throws IOException {
        var file=buildExcel(LecturerExcelImportService.REQUIRED_HEADERS,List.of(
                List.of("GV101","Fixture","1","testa@qnu.edu.vn","","8")));
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByRoleName("ROLE_TEACHER")).thenReturn(Optional.of(new Role(3L,"ROLE_TEACHER")));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("hash");
        when(userRepository.countCrossColumnLoginConflicts(anyList())).thenReturn(1L);
        assertThatThrownBy(() -> importService.importLecturersFromExcel(file)).isInstanceOf(BusinessException.class);
        var ordered=org.mockito.Mockito.inOrder(roleRepository,userRepository);
        ordered.verify(roleRepository).lockAccountIdentifierNamespace();
        ordered.verify(userRepository).saveAll(anyList());
        ordered.verify(userRepository).flush();
        ordered.verify(userRepository).countCrossColumnLoginConflicts(anyList());
    }

    @Test
    void roundedNumericDepartmentCannotBeAcceptedByPreview() throws IOException {
        byte[] bytes;
        try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("GiangVien");
            var header = sheet.createRow(0);
            var headers = headersWithDepartment();
            for (int i = 0; i < headers.size(); i++) header.createCell(i).setCellValue(headers.get(i));
            var row = sheet.createRow(1);
            List<String> values = List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8");
            for (int i = 0; i < values.size(); i++) row.createCell(i).setCellValue(values.get(i));
            row.createCell(6).setCellValue(9_223_372_036_854_776_000d);
            workbook.write(out); bytes = out.toByteArray();
        }
        var file = new MockMultipartFile("file", "lecturers.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        var result = importService.previewLecturersExcel(file);
        assertThat(result.clean()).isFalse();
        assertThat(result.failedRows()).isEqualTo(1);
        assertThat(result.issues()).singleElement().satisfies(issue -> assertThat(issue.field()).isEqualTo("departmentId"));
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
    }

    @Test
    void optionalDepartmentUsesExactBigintAndDoesNotInferFromFaculty() throws IOException {
        var file = buildExcel(headersWithDepartment(), List.of(
                List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8", "9223372036854775807"),
                List.of("GV102", "Test B", "1", "testb@qnu.edu.vn", "", "8", "")));
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByRoleName("ROLE_TEACHER")).thenReturn(Optional.of(new Role(3L, "ROLE_TEACHER")));
        when(userRepository.findByUsername(anyString())).thenAnswer(inv -> Optional.of(
                User.builder().username(inv.getArgument(0)).role(new Role(3L, "ROLE_TEACHER")).build()));

        var result = importService.importLecturersFromExcel(file);

        assertThat(result.getImportedRows()).isEqualTo(2);
        verify(invigilatorRepository).saveAll(org.mockito.ArgumentMatchers.argThat(rows -> {
            var saved = new ArrayList<Invigilator>();
            rows.forEach(saved::add);
            return saved.size() == 2 && Long.valueOf(Long.MAX_VALUE).equals(saved.get(0).getDepartmentId())
                    && saved.get(1).getDepartmentId() == null;
        }));
    }

    @Test
    void roleCollisionReportsRowAndRejectsEntireWorkbookBeforeWriting() throws IOException {
        var file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of(
                List.of("GV101", "GV A", "1", "a@qnu.edu.vn", "", "8"),
                List.of("GV102", "GV B", "1", "b@qnu.edu.vn", "", "8")));
        var other = User.builder().username("GV102").role(new Role(1L, "ROLE_ADMIN")).build();
        when(invigilatorRepository.findAll()).thenReturn(List.of());
        when(userRepository.findByUsername(anyString())).thenAnswer(inv ->
                "GV102".equals(inv.getArgument(0)) ? Optional.of(other) : Optional.empty());

        var result = importService.importLecturersFromExcel(file);
        assertThat(result.getTotalRows()).isEqualTo(2);
        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getFailedRows()).isEqualTo(1);
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getRow()).isEqualTo(3);
            assertThat(error.getField()).isEqualTo("teacherCode");
        });
        assertThat(other.isLocked()).isFalse();
        verify(invigilatorRepository, never()).saveAll(anyList());
        verify(userRepository, never()).saveAll(anyList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "9223372036854775808", "1e3"})
    void optionalDepartmentRejectsInvalidIdsWithoutImportingAnyRows(String department) throws IOException {
        var file = buildExcel(headersWithDepartment(), List.of(
                List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8", department),
                List.of("GV102", "Test B", "1", "testb@qnu.edu.vn", "", "8", "391")));
        when(invigilatorRepository.findAll()).thenReturn(List.of());

        var result = importService.importLecturersFromExcel(file);

        assertThat(result.getImportedRows()).isZero();
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getRow()).isEqualTo(2);
            assertThat(error.getField()).isEqualTo("departmentId");
        });
        verify(invigilatorRepository, never()).saveAll(anyList());
    }

    @Test
    void optionalDepartmentRejectsRoundedExcelNumericCell() throws IOException {
        var text = buildExcel(headersWithDepartment(), List.of(
                List.of("GV101", "Test A", "1", "testa@qnu.edu.vn", "", "8", "9007199254740993")));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(text.getBytes()));
             var out = new ByteArrayOutputStream()) {
            workbook.getSheetAt(0).getRow(1).getCell(6).setCellValue(9_007_199_254_740_992d);
            workbook.write(out);
            var result = importService.importLecturersFromExcel(new MockMultipartFile("file", "lecturers.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray()));
            assertThat(result.getErrors()).singleElement().satisfies(error ->
                    assertThat(error.getField()).isEqualTo("departmentId"));
            verify(invigilatorRepository, never()).saveAll(anyList());
        }
    }

    @Nested
    @DisplayName("Happy Path & Faculty / Quota Boundary Equivalence")
    class HappyPathTests {

        @Test
        @DisplayName("importLecturersFromExcel_WhenValidWithAllFacultiesAndQuotaBoundaries_ShouldSaveAndProvisionUsers")
        void importLecturersFromExcel_WhenValidWithAllFacultiesAndQuotaBoundaries_ShouldSaveAndProvisionUsers() throws IOException {
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(
                            List.of("gv101", "TS. Nguyễn Văn A", "Công nghệ Thông tin", "NVA@QNU.EDU.VN", "0912345678", "1"),
                            List.of("GV102", "ThS. Trần Thị B", "Toán và Thống kê", "ttb@qnu.edu.vn", "", "30"),
                            List.of("GV103", "ThS. Lê C", "Kinh tế & Kế toán", "lc@qnu.edu.vn", "0912345670", "8"),
                            List.of("GV104", "ThS. Phạm D", "Kỹ thuật & Công nghệ", "pd@qnu.edu.vn", "0912345671", "10"),
                            List.of("GV105", "ThS. Võ E", "Ngoại ngữ", "ve@qnu.edu.vn", "0912345672", "15")
                    )
            );

            when(invigilatorRepository.findAll()).thenReturn(List.of());
            when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
            when(roleRepository.findByRoleName("ROLE_TEACHER"))
                    .thenReturn(Optional.of(new Role(3L, "ROLE_TEACHER")));
            when(userRepository.findByUsername("GV101")).thenReturn(Optional.of(
                    User.builder().username("GV101").role(new Role(3L, "ROLE_TEACHER")).isLocked(true).build()));
            var seen = new java.util.HashSet<java.util.UUID>();
            when(passwordEncoder.encode(any(CharSequence.class))).thenAnswer(call -> {
                java.util.UUID token;
                try { token = java.util.UUID.fromString(call.getArgument(0).toString()); }
                catch (IllegalArgumentException ex) { throw new AssertionError("Initial credential must be generated per account"); }
                if (token.version() != 4 || !seen.add(token)) {
                    throw new AssertionError("Each imported account needs a distinct opaque value");
                }
                return "synthetic-encoder-result";
            });

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);

            assertThat(result.getTotalRows()).isEqualTo(5);
            assertThat(result.getImportedRows()).isEqualTo(5);
            assertThat(result.getFailedRows()).isZero();
            assertThat(result.getErrors()).isEmpty();
            verify(invigilatorRepository).saveAll(anyList());
            assertThat(seen.size()).isEqualTo(4);
            verify(userRepository).saveAll(org.mockito.ArgumentMatchers.argThat(accounts -> {
                List<com.ess.modules.auth.entity.User> createdUsers = new ArrayList<>();
                accounts.forEach(createdUsers::add);
                return createdUsers.size() == 4 && createdUsers.stream().allMatch(u ->
                        "ROLE_TEACHER".equals(u.getRole().getRoleName()) && !u.isLocked()
                                && "synthetic-encoder-result".equals(u.getPasswordHash())
                                && !"GV101".equals(u.getUsername()));
            }));
        }

        @Test
        @DisplayName("ESS-50: import 'Kinh tế & Kế toán' phải dùng facultyId 3 (V23), không phải 2/Toán")
        void importLecturersFromExcel_WhenKinhTeKetoan_ShouldUseV23Faculty3() throws IOException {
            List<Invigilator> saved = new ArrayList<>();
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(List.of("GV103", "ThS. Lê C", "Kinh tế & Kế toán", "lc@qnu.edu.vn", "0912345670", "8"))
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());
            when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> {
                saved.clear();
                saved.addAll(inv.getArgument(0));
                return inv.getArgument(0);
            });
            when(roleRepository.findByRoleName("ROLE_TEACHER"))
                    .thenReturn(Optional.of(new Role(3L, "ROLE_TEACHER")));
            when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("hashed");

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);

            assertThat(result.getImportedRows()).isEqualTo(1);
            assertThat(result.getFailedRows()).isZero();
            assertThat(saved).hasSize(1);
            assertThat(saved.get(0).getFacultyId()).isEqualTo(3L);
        }

        @Test
        @DisplayName("generateTemplate_ShouldProduceExact6RequiredHeadersAndSampleRow")
        void generateTemplate_ShouldProduceExact6RequiredHeadersAndSampleRow() throws IOException {
            byte[] bytes = importService.generateTemplate();

            assertThat(bytes).isNotEmpty();
            try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                Row header = wb.getSheetAt(0).getRow(0);
                assertThat(header.getLastCellNum()).isEqualTo((short) 6);
                assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Mã GV");
                assertThat(header.getCell(5).getStringCellValue()).isEqualTo("Định mức");
            }
        }
    }

    @Nested
    @DisplayName("Strict Header, Structure & File Validation")
    class StructureValidationTests {

        @Test
        @DisplayName("importLecturersFromExcel_WhenExtraColumnPresent_ShouldThrowBusinessException")
        void importLecturersFromExcel_WhenExtraColumnPresent_ShouldThrowBusinessException() throws IOException {
            MockMultipartFile file = buildExcel(
                    List.of("Mã GV", "Họ và Tên", "Khoa / Bộ môn", "Email", "Số điện thoại", "Định mức", "Ghi chú thừa"),
                    List.of(List.of("GV101", "TS. Nguyễn Văn A", "1", "nva@qnu.edu.vn", "0912345678", "8", "abc"))
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> importService.importLecturersFromExcel(file))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("cột thừa");
            verify(invigilatorRepository, never()).saveAll(any());
        }

        @Test
        @DisplayName("importLecturersFromExcel_WhenMissingRequiredColumn_ShouldThrowBusinessException")
        void importLecturersFromExcel_WhenMissingRequiredColumn_ShouldThrowBusinessException() throws IOException {
            MockMultipartFile file = buildExcel(
                    List.of("Mã GV", "Họ và Tên", "Email", "Định mức"),
                    List.of(List.of("GV101", "TS. Nguyễn Văn A", "nva@qnu.edu.vn", "8"))
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> importService.importLecturersFromExcel(file))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("thiếu cột bắt buộc");
            verify(invigilatorRepository, never()).saveAll(any());
        }

        @Test
        @DisplayName("importLecturersFromExcel_WhenOnlyHeaderRowAndZeroDataRows_ShouldThrowBusinessException")
        void importLecturersFromExcel_WhenOnlyHeaderRowAndZeroDataRows_ShouldThrowBusinessException() throws IOException {
            MockMultipartFile file = buildExcel(LecturerExcelImportService.REQUIRED_HEADERS, List.of());
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> importService.importLecturersFromExcel(file))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("không chứa dòng dữ liệu");
        }

        @Test
        @DisplayName("importLecturersFromExcel_WhenCorruptedBytes_ShouldThrowBusinessException")
        void importLecturersFromExcel_WhenCorruptedBytes_ShouldThrowBusinessException() {
            MockMultipartFile broken = new MockMultipartFile(
                    "file", "broken.xlsx", "application/octet-stream",
                    "not-a-valid-zip-excel".getBytes(StandardCharsets.UTF_8));
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            assertThatThrownBy(() -> importService.importLecturersFromExcel(broken))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Không thể đọc file Excel");
            verify(invigilatorRepository, never()).saveAll(any());
        }
    }

    @Nested
    @DisplayName("Duplicates, Boundary Values & ACID Rollback")
    class RowValidationAndRollbackTests {

        @Test
        @DisplayName("importLecturersFromExcel_WhenDuplicateCodeOrEmailInDbOrFile_ShouldRejectAllWithoutSaving")
        void importLecturersFromExcel_WhenDuplicateCodeOrEmailInDbOrFile_ShouldRejectAllWithoutSaving() throws IOException {
            Invigilator existing = Invigilator.builder()
                    .teacherCode("GV001")
                    .email("gv001@qnu.edu.vn")
                    .build();
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(
                            List.of("GV001", "Trùng mã DB", "1", "unique1@qnu.edu.vn", "0912345671", "8"),
                            List.of("GV200", "Trùng email DB", "1", "GV001@QNU.EDU.VN", "0912345672", "8"),
                            List.of("GV201", "Hợp lệ gốc", "1", "gv201@qnu.edu.vn", "0912345673", "8"),
                            List.of("GV201", "Trùng mã file", "1", "gv201@qnu.edu.vn", "0912345674", "8")
                    )
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of(existing));

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);

            assertThat(result.getTotalRows()).isEqualTo(4);
            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getFailedRows()).isEqualTo(3);
            assertThat(result.getErrors()).hasSize(4);
            verify(invigilatorRepository, never()).saveAll(any());
            verify(userRepository, never()).saveAll(any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-5", "31", "abc", ""})
        @DisplayName("importLecturersFromExcel_WhenQuotaOutOfBounds_ShouldReportQuotaErrorAndNotSave")
        void importLecturersFromExcel_WhenQuotaOutOfBounds_ShouldReportQuotaErrorAndNotSave(String badQuota) throws IOException {
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(List.of("GV300", "TS. A", "1", "gv300@qnu.edu.vn", "0912345678", badQuota))
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);

            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getFailedRows()).isEqualTo(1);
            assertThat(result.getErrors()).anyMatch(e -> "maxDutySlots".equals(e.getField()));
            verify(invigilatorRepository, never()).saveAll(any());
        }

        @ParameterizedTest
        @CsvSource({
                "0, bad@gmail.com",
                "6, invalid-email",
                "Khoa Không Tồn Tại, ''"
        })
        @DisplayName("importLecturersFromExcel_WhenInvalidFacultyOrEmail_ShouldCollectAllRowErrors")
        void importLecturersFromExcel_WhenInvalidFacultyOrEmail_ShouldCollectAllRowErrors(
                String badFaculty, String badEmail) throws IOException {
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(List.of("GV301", "", badFaculty, badEmail, "0912345678", "8"))
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);

            assertThat(result.getImportedRows()).isZero();
            assertThat(result.getFailedRows()).isEqualTo(1);
            assertThat(result.getErrors())
                    .extracting("field")
                    .contains("fullName", "facultyId", "email");
            verify(invigilatorRepository, never()).saveAll(any());
        }
    }

    @Nested
    @DisplayName("ESS-50/ESS-178: Excel Kinh tế & Kế toán -> HC-06")
    class EndToEndKinhTeTest {

        @Test
        @DisplayName("import Excel KTKT rồi HC-06 chấp nhận 2 GV KTKT và chặn GV CNTT")
        void importExcelKinhTeKetoan_ThenHC06UsesImportedFaculty3() throws IOException {
            List<Invigilator> saved = new ArrayList<>();
            MockMultipartFile file = buildExcel(
                    LecturerExcelImportService.REQUIRED_HEADERS,
                    List.of(
                            List.of("GV201", "TS. KT A", "Kinh tế & Kế toán", "kta@qnu.edu.vn", "", "8"),
                            List.of("GV202", "ThS. KT B", "Kinh tế & Kế toán", "ktb@qnu.edu.vn", "", "8")
                    )
            );
            when(invigilatorRepository.findAll()).thenReturn(List.of());
            when(invigilatorRepository.saveAll(anyList())).thenAnswer(inv -> {
                saved.addAll(inv.getArgument(0));
                return inv.getArgument(0);
            });
            when(roleRepository.findByRoleName("ROLE_TEACHER"))
                    .thenReturn(Optional.of(new Role(3L, "ROLE_TEACHER")));
            when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
            when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("hashed");

            ExcelImportResultDTO result = importService.importLecturersFromExcel(file);
            assertThat(result.getImportedRows()).isEqualTo(2);
            assertThat(saved).allSatisfy(v -> assertThat(v.getFacultyId()).isEqualTo(3L));

            Subject subject = Subject.builder()
                    .id(1L)
                    .subjectCode("KT101")
                    .subjectName("Kinh tế & Kế toán")
                    .faculty("Kinh tế & Kế toán")
                    .isGeneral(false)
                    .examFormat("THEORY")
                    .specialRoomRequirement("NONE")
                    .build();
            ExamSession session = ExamSession.builder()
                    .id(1L)
                    .examDate(LocalDate.of(2026, 12, 20))
                    .timeSlot(1)
                    .room(Room.builder().id(1L).roomCode("A101").capacity(40).roomType("THEORY").isActive(true).build())
                    .subject(subject)
                    .invigilators(new ArrayList<>(saved))
                    .registrations(List.of())
                    .build();

            HardConstraintValidator validator = new HardConstraintValidator();
            List<Conflict> conflicts = validator.validateAll9HardConstraints(List.of(session), List.of(), true);
            assertThat(conflicts).noneMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType()));

            Invigilator cntt = Invigilator.builder()
                    .id(99L)
                    .teacherCode("GV999")
                    .fullName("GV CNTT")
                    .facultyId(1L)
                    .departmentId(10L)
                    .maxDutySlots(8)
                    .isActive(true)
                    .build();
            session.getInvigilators().set(0, cntt);
            List<Conflict> bad = validator.validateAll9HardConstraints(List.of(session), List.of(), true);
            assertThat(bad).anyMatch(c -> "HC06_FACULTY_MISMATCH".equals(c.getConflictType()));
        }
    }
}
