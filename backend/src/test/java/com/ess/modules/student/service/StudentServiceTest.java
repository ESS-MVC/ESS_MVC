package com.ess.modules.student.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.impl.StudentServiceImpl;
import jakarta.persistence.EntityManager;
import jakarta.persistence.NonUniqueResultException;
import jakarta.persistence.Query;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentServiceTest {

    @Mock
    private EntityManager entityManager;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private StudentEnrollmentRepository studentEnrollmentRepository;

    @Mock
    private StudentRegistrationRepository registrationRepository;

    @Mock
    private SubjectRepository subjectRepository;

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private StudentAccountProvisioningService accountProvisioning;

    @Spy
    private StudentImportHelper importHelper = new StudentImportHelper();

    @Spy
    private StudentFlagClassifier flagClassifier = new StudentFlagClassifier();

    @Spy
    private StudentMapper studentMapper = new StudentMapper();

    @InjectMocks
    private StudentServiceImpl studentService;

    private static final String SEMESTER_ID = "2024.1";

    private MockMultipartFile createExcelFile(String filename, List<List<String>> dataRows) throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Students");
            Row headerRow = sheet.createRow(0);
            String[] headers = {
                    "STT", "Mã sinh viên", "Họ và tên", "Ngày sinh",
                    "Giới tính", "Lớp", "Khoa", "Mã môn học",
                    "Tên môn học", "Mã lớp học phần"
            };
            for (int i = 0; i < headers.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(headers[i]);
            }
            for (int r = 0; r < dataRows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> values = dataRows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    Cell cell = row.createCell(c);
                    cell.setCellValue(values.get(c));
                }
            }
            workbook.write(out);
            return new MockMultipartFile(
                    "file",
                    filename,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray()
            );
        }
    }

    private List<String> createValidRow(String stt, String studentCode, String subjectCode) {
        return List.of(
                stt,
                studentCode,
                "Nguyễn Văn A",
                "15/05/2003",
                "Nam",
                "CNTT1-K62",
                "Công nghệ Thông tin",
                subjectCode,
                "Cấu trúc dữ liệu và giải thuật",
                "IT3011_01"
        );
    }

    @Test
    @DisplayName("[ESS-38] Case 1: Import file hợp lệ 100% -> Batch-load không N+1 và lưu thành công")
    void importStudents_WhenValidFile_ShouldImportSuccessfullyAndMatchCount() throws IOException {
        List<List<String>> rows = List.of(
                createValidRow("1", "20210001", "IT3011"),
                createValidRow("2", "20210002", "IT3011")
        );
        MockMultipartFile file = createExcelFile("valid_students.xlsx", rows);

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of());
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of());

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response).isNotNull();
        assertThat(response.getTotalRows()).isEqualTo(2);
        assertThat(response.getImportedRows()).isEqualTo(2);
        assertThat(response.getFailedRows()).isZero();
        assertThat(response.getErrors()).isEmpty();

        var accountOrder=org.mockito.Mockito.inOrder(accountProvisioning);
        accountOrder.verify(accountProvisioning).lockIdentifierNamespaceForImport();
        accountOrder.verify(accountProvisioning).conflictingStudentCodes(anyCollection());
        accountOrder.verify(accountProvisioning).provision(anyCollection());
        verify(studentRepository, times(1)).findByStudentCodeIn(anyCollection());
        verify(studentEnrollmentRepository, times(1)).findBySemesterId(SEMESTER_ID);
        verify(studentRepository).saveAll(anyCollection());
        verify(studentEnrollmentRepository).saveAll(anyCollection());
    }

    @Test
    @DisplayName("[ESS-38] Case 2: File null hoặc rỗng -> Ném BusinessException ('File Excel không được để trống')")
    void importStudents_WhenFileIsNull_ShouldThrowBusinessException() {
        assertThatThrownBy(() -> studentService.importStudentsFromExcel(null, SEMESTER_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("File Excel không được để trống");

        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[0]);
        assertThatThrownBy(() -> studentService.importStudentsFromExcel(emptyFile, SEMESTER_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("File Excel không được để trống");
    }

    @Test
    @DisplayName("[ESS-38] Case 3: File sai định dạng extension -> Ném BusinessException")
    void importStudents_WhenFileHasInvalidExtension_ShouldThrowBusinessException() {
        MockMultipartFile txtFile = new MockMultipartFile("file", "students.txt", "text/plain", "dummy content".getBytes());

        assertThatThrownBy(() -> studentService.importStudentsFromExcel(txtFile, SEMESTER_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Định dạng file không hợp lệ");
    }

    @Test
    @DisplayName("[ESS-38] Case 4: File có MSSV sai định dạng -> Rollback, trả về danh sách lỗi chỉ rõ cột studentCode")
    void importStudents_WhenStudentCodeInvalid_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "123", "Nguyễn Văn A", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("invalid_mssv.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).hasSize(1);
        ErrorDetail error = response.getErrors().getFirst();
        assertThat(error.getRow()).isEqualTo(2);
        assertThat(error.getField()).isEqualTo("studentCode");

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
        verify(studentEnrollmentRepository, never()).save(any());
        verify(studentEnrollmentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 5: File có ngày sinh không đúng định dạng (VD: '32/13/2004') -> Rollback, báo lỗi ngày sinh")
    void importStudents_WhenDateOfBirthInvalidFormat_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "32/13/2004", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("invalid_dob.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("dateOfBirth"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 6: File có ngày sinh ở tương lai -> Rollback, báo lỗi")
    void importStudents_WhenDateOfBirthInFuture_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "01/01/2099", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("future_dob.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("dateOfBirth") && e.getReason().contains("tương lai"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 7: File có 2 dòng trùng lặp cùng 1 MSSV và cùng 1 Mã môn học -> Bắt lỗi trùng lặp nội bộ file")
    void importStudents_WhenDuplicateInSameFile_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                createValidRow("1", "20210001", "IT3011"),
                createValidRow("2", "20210001", "IT3011")
        );
        MockMultipartFile file = createExcelFile("duplicate_in_file.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isGreaterThan(0);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).anyMatch(e -> e.getReason().contains("file"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 8: MSSV đã đăng ký môn học này trong CSDL ở kỳ hiện tại -> Bắt lỗi trùng lặp qua batch load")
    void importStudents_WhenDuplicateInDatabase_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                createValidRow("1", "20210001", "IT3011")
        );
        MockMultipartFile file = createExcelFile("duplicate_db.xlsx", rows);

        StudentEnrollment existingEnrollment = StudentEnrollment.builder()
                .studentCode("20210001")
                .subjectCode("IT3011")
                .semesterId(SEMESTER_ID)
                .build();
        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID))
                .thenReturn(List.of(existingEnrollment));

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).anyMatch(e -> e.getReason().contains("đã tồn tại trong CSDL") || e.getReason().contains("CSDL"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 9: Thiếu Họ và tên sinh viên -> Bắt lỗi trường bắt buộc")
    void importStudents_WhenMissingFullName_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("missing_name.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("fullName"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 10: Thiếu Mã môn học -> Bắt lỗi trường bắt buộc")
    void importStudents_WhenMissingSubjectCode_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "15/05/2003", "Nam", "CNTT1", "CNTT", "", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("missing_subject.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("subjectCode"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 11: File nhiều dòng lỗi đồng thời -> Gom đầy đủ danh sách chi tiết tất cả các lỗi trong mảng errors")
    void importStudents_WhenMultipleRowsHaveErrors_ShouldCollectAllErrors() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "INVALID_CODE_1234567890", "Nguyễn Văn A", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01"),
                List.of("2", "20210002", "", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01"),
                List.of("3", "20210003", "Lê Văn C", "32/13/2004", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("multiple_errors.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getTotalRows()).isEqualTo(3);
        assertThat(response.getFailedRows()).isEqualTo(3);
        assertThat(response.getImportedRows()).isZero();
        assertThat(response.getErrors()).hasSizeGreaterThanOrEqualTo(3);

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 12: Đảm bảo khi có lỗi xảy ra, Repository.save() và saveAll() KHÔNG được thực thi")
    void importStudents_WhenValidationFails_ShouldNeverCallSaveOrSaveAll() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "SHORT", "Nguyễn Văn A", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("error_strict_rollback.xlsx", rows);

        studentService.importStudentsFromExcel(file, SEMESTER_ID);

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
        verify(studentEnrollmentRepository, never()).save(any());
        verify(studentEnrollmentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 13: Thiếu Mã lớp học phần -> Bắt lỗi trường bắt buộc")
    void importStudents_WhenMissingCourseClassCode_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "15/05/2003", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "")
        );
        MockMultipartFile file = createExcelFile("missing_course_class.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("courseClassCode"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 14: Thiếu Lớp sinh hoạt -> Bắt lỗi trường bắt buộc")
    void importStudents_WhenMissingClassName_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "15/05/2003", "Nam", "", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("missing_class_name.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("className"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 15: Tuổi sinh viên không hợp lệ (< 17 hoặc > 60) -> Báo lỗi tuổi")
    void importStudents_WhenAgeOutOfBounds_ShouldReturnErrorsAndRollback() throws IOException {
        List<List<String>> rows = List.of(
                List.of("1", "20210001", "Nguyễn Văn A", "15/05/2020", "Nam", "CNTT1", "CNTT", "IT3011", "CTDL", "IT3011_01")
        );
        MockMultipartFile file = createExcelFile("invalid_age.xlsx", rows);

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getFailedRows()).isEqualTo(1);
        assertThat(response.getErrors()).anyMatch(e -> e.getField().equals("dateOfBirth") && e.getReason().contains("Tuổi sinh viên không hợp lệ"));

        verify(studentRepository, never()).save(any());
        verify(studentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-38] Case 16: Sinh viên đã tồn tại trong CSDL -> Tái sử dụng Student và chỉ tạo mới StudentEnrollment")
    void importStudents_WhenStudentExistsInDatabase_ShouldReuseStudentAndCreateNewEnrollment() throws IOException {
        List<List<String>> rows = List.of(
                createValidRow("1", "20210001", "IT3011")
        );
        MockMultipartFile file = createExcelFile("existing_student.xlsx", rows);

        Student existingStudent = Student.builder()
                .id(100L)
                .studentCode("20210001")
                .fullName("Nguyễn Văn A")
                .build();

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of());
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of(existingStudent));

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getImportedRows()).isEqualTo(1);
        assertThat(response.getFailedRows()).isZero();

        verify(studentRepository, never()).save(any());
        verify(studentEnrollmentRepository).saveAll(anyCollection());
    }

    @Test
    @DisplayName("[ESS-88] Thuật toán đối soát gắn cờ sinh viên học lại / trễ hạn (K46 thi lại môn tiên quyết)")
    void testFlagRetakeAndAcceleratedStudents_FlagRetake() {
        List<StudentDTO> list = new ArrayList<>();
        list.add(StudentDTO.builder().mssv("4651050001").fullName("Võ Thành Đạt").subjectCode("1050273").build());
        list.add(StudentDTO.builder().mssv("4651050002").fullName("Nguyễn Huỳnh Như").subjectCode("1010038").build());
        list.add(StudentDTO.builder().mssv("4551050012").fullName("Nguyễn Văn Cường").subjectCode("1050273").build());

        when(subjectRepository.findBySubjectCode("1010038"))
                .thenReturn(Optional.of(Subject.builder().subjectCode("1010038").isGeneral(true).build()));
        when(subjectRepository.findBySubjectCode("1050273"))
                .thenReturn(Optional.of(Subject.builder().subjectCode("1050273").isGeneral(false).build()));

        List<StudentDTO> flagged = studentService.flagRetakeAndAcceleratedStudents(list);

        assertNotNull(flagged);
        assertEquals(3, flagged.size());
        assertFalse(flagged.get(0).isRetake());
        assertFalse(flagged.get(1).isRetake());
        assertTrue(flagged.get(2).isRetake());
        assertFalse(flagged.get(1).isAccelerated());
    }

    @Test
    @DisplayName("[ESS-88] Thuật toán đối soát động gắn cờ sinh viên học vượt (khóa K47 > khóa chuẩn batch K46)")
    void testFlagRetakeAndAcceleratedStudents_FlagAccelerated() {
        List<StudentDTO> list = new ArrayList<>();
        list.add(StudentDTO.builder().mssv("4651050001").fullName("Võ Thành Đạt").build());
        list.add(StudentDTO.builder().mssv("4651050003").fullName("Trần Minh Tâm").build());
        list.add(StudentDTO.builder().mssv("4751050008").fullName("Đặng Gia Kiệt").build());

        List<StudentDTO> flagged = studentService.flagRetakeAndAcceleratedStudents(list);

        assertNotNull(flagged);
        assertEquals(3, flagged.size());
        assertFalse(flagged.get(0).isAccelerated());
        assertTrue(flagged.get(2).isAccelerated());
        assertFalse(flagged.get(2).isRetake());
    }

    @Test
    @DisplayName("[ESS-88] Thuật toán đối soát động gắn cờ sinh viên học ghép liên khoa theo khoa chủ quản của môn học")
    void testFlagRetakeAndAcceleratedStudents_FlagCrossEnrolled() {
        List<StudentDTO> list = new ArrayList<>();
        list.add(StudentDTO.builder().mssv("4651010001").fullName("SV Chủ quản 1").subjectCode("MKT101").faculty("Khoa Kinh tế").build());
        list.add(StudentDTO.builder().mssv("4651010002").fullName("SV Chủ quản 2").subjectCode("MKT101").faculty("Khoa Kinh tế").build());
        list.add(StudentDTO.builder().mssv("4651050015").fullName("Lê Thị Minh Ngọc").subjectCode("MKT101").faculty("Khoa Toán và Thống kê").build());

        List<StudentDTO> flagged = studentService.flagRetakeAndAcceleratedStudents(list);

        assertNotNull(flagged);
        assertEquals(3, flagged.size());
        assertFalse(flagged.get(0).isCrossEnrolled());
        assertFalse(flagged.get(1).isCrossEnrolled());
        assertTrue(flagged.get(2).isCrossEnrolled());
    }

    @Test
    @DisplayName("[ESS-88] Import CSV có UTF-8 BOM từ Frontend -> Lưu thật xuống DB (students + student_enrollments) và trả về số lượng")
    void importStudentsFromExcel_WhenValidCsvWithBom_ShouldPersistAndReturnCount() {
        String csvContent = "\uFEFFMSSV,Họ và tên,Mã học phần\n"
                + "4651050001,Võ Thành Đạt,1050273\n"
                + "4651050002,Nguyễn Huỳnh Như,1050273\n";
        MockMultipartFile csvFile = new MockMultipartFile(
                "file",
                "students.csv",
                "text/csv",
                csvContent.getBytes(StandardCharsets.UTF_8)
        );

        when(examScheduleRepository.findAll()).thenReturn(List.of(
                ExamSchedule.builder().academicTerm("2025-2026-HK1").build()
        ));
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of());
        when(studentEnrollmentRepository.findBySemesterId("2025-2026-HK1")).thenReturn(List.of());
        when(subjectRepository.findBySubjectCode("1050273"))
                .thenReturn(Optional.of(Subject.builder().subjectCode("1050273").subjectName("Lập trình cơ bản").build()));

        int importedCount = studentService.importStudentsFromExcel(csvFile);

        assertEquals(2, importedCount);
        var accountOrder=org.mockito.Mockito.inOrder(accountProvisioning);
        accountOrder.verify(accountProvisioning).lockIdentifierNamespaceForImport();
        accountOrder.verify(accountProvisioning).conflictingStudentCodes(anyCollection());
        accountOrder.verify(accountProvisioning).provision(anyCollection());
        verify(studentRepository).saveAll(anyCollection());
        verify(studentEnrollmentRepository).saveAll(anyCollection());
    }

    @Test
    @DisplayName("[ESS-88] Import Excel 3 cột có ô MSSV dạng numeric -> Đọc an toàn và lưu DB thành công")
    void importStudentsFromExcel_WhenNumericMssvCell_ShouldParseSafelyAndSave() throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Import");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("MSSV");
            header.createCell(1).setCellValue("Họ và tên");
            header.createCell(2).setCellValue("Mã học phần");

            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(4651050001d);
            row.createCell(1).setCellValue("Võ Thành Đạt");
            row.createCell(2).setCellValue("1050273");

            workbook.write(out);
            MockMultipartFile xlsxFile = new MockMultipartFile(
                    "file",
                    "quick_import.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray()
            );

            when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of());
            when(studentEnrollmentRepository.findBySemesterId("HK1-2026-2027")).thenReturn(List.of());

            int importedCount = studentService.importStudentsFromExcel(xlsxFile);

            assertEquals(1, importedCount);
            verify(studentRepository).saveAll(anyCollection());
            verify(studentEnrollmentRepository).saveAll(anyCollection());
        }
    }

    @Test
    @DisplayName("[ESS-88] Import CSV có MSSV không hợp lệ -> Ném BusinessException và không ghi DB")
    void importStudentsFromExcel_WhenCsvHasInvalidMssv_ShouldThrowAndNeverSave() {
        String csvContent = "MSSV,Họ và tên,Mã học phần\n123,Sinh viên lỗi,1050273\n";
        MockMultipartFile badCsv = new MockMultipartFile(
                "file",
                "invalid.csv",
                "text/csv",
                csvContent.getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> studentService.importStudentsFromExcel(badCsv))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Mã sinh viên không hợp lệ");

        verify(studentRepository, never()).saveAll(anyCollection());
        verify(studentEnrollmentRepository, never()).saveAll(anyCollection());
    }

    @Test
    @DisplayName("[ESS-88] getAllRegistrations trả về cả dữ liệu vừa import trong student_enrollments khi chưa có exam_session")
    void getAllRegistrations_WhenEnrollmentsExistWithoutSession_ShouldIncludeThem() {
        Student student = Student.builder()
                .studentCode("4651050009")
                .fullName("Sinh viên Mới Import")
                .className("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(46)
                .build();
        StudentEnrollment enrollment = StudentEnrollment.builder()
                .id(50L)
                .student(student)
                .studentCode("4651050009")
                .subjectCode("1050273")
                .subjectName("Lập trình cơ bản")
                .courseClassCode("IMPORT")
                .semesterId("HK1-2026-2027")
                .enrollmentType(EnrollmentType.RETAKE)
                .build();

        when(registrationRepository.findAll()).thenReturn(List.of());
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of(enrollment));

        List<StudentDTO> result = studentService.getAllRegistrations();

        assertThat(result).hasSize(1);
        StudentDTO dto = result.getFirst();
        assertEquals("4651050009", dto.getMssv());
        assertEquals("K46", dto.getCohort());
        assertTrue(dto.isRetake());
        assertFalse(dto.isAccelerated());
        assertFalse(dto.isCrossEnrolled());
    }

    @Test
    @DisplayName("[ESS-88] Lấy tất cả sinh viên ánh xạ đầy đủ thông tin môn học, lớp, ngành và cờ")
    void testGetAllRegistrations_MapsFullDetails() {
        Subject subject = Subject.builder()
                .subjectCode("1050273")
                .subjectName("Lập trình cơ bản")
                .build();

        ExamSession session = ExamSession.builder()
                .id(6L)
                .subject(subject)
                .build();

        StudentRegistration reg = StudentRegistration.builder()
                .id(101L)
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .major("Công nghệ Thông tin")
                .sbd("SBD-001")
                .seatNumber(1)
                .examSession(session)
                .build();

        when(registrationRepository.findAll()).thenReturn(List.of(reg));

        List<StudentDTO> result = studentService.getAllRegistrations();

        assertNotNull(result);
        assertEquals(1, result.size());
        StudentDTO dto = result.get(0);
        assertEquals("4651050001", dto.getMssv());
        assertEquals("Võ Thành Đạt", dto.getFullName());
        assertEquals("K46A CNTT", dto.getClassGroup());
        assertEquals("Khoa Công nghệ Thông tin", dto.getFaculty());
        assertEquals("Công nghệ Thông tin", dto.getMajor());
        assertEquals("K46", dto.getCohort());
        assertEquals("1050273", dto.getSubjectCode());
        assertEquals("Lập trình cơ bản", dto.getSubjectName());
        assertEquals("SBD-001", dto.getSbd());
        assertEquals(1, dto.getSeatNumber());
        assertEquals("Võ Thành", dto.getMiddleName());
        assertEquals("Đạt", dto.getFirstName());
        assertFalse(dto.isRetake());
        assertFalse(dto.isAccelerated());
        assertFalse(dto.isCrossEnrolled());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("[ESS-86][ESS-87] Import hiệu năng 550 sinh viên -> Không N+1 query, tách middleName/firstName và tự động gắn cờ")
    void importStudents_When550RowsValid_ShouldBatchLoadWithoutNPlusOneAndAutoFlag() throws IOException {
        List<List<String>> rows = new ArrayList<>(550);
        for (int i = 1; i <= 550; i++) {
            String studentCode = (i == 1)
                    ? String.format("445105%04d", i)
                    : String.format("465105%04d", i);
            String className = (i == 1) ? "K44A-CNTT" : "K46A-CNTT";
            rows.add(List.of(
                    String.valueOf(i),
                    studentCode,
                    "Nguyễn Thị Thu Hương",
                    "15/05/2003",
                    "Nữ",
                    className,
                    "Khoa Công nghệ Thông tin",
                    "IT3011",
                    "Cấu trúc dữ liệu",
                    "K45_IT3011_01"
            ));
        }

        MockMultipartFile file = createExcelFile("students_550.xlsx", rows);
        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of());
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of());

        StudentImportResultResponse response = studentService.importStudentsFromExcel(file, SEMESTER_ID);

        assertThat(response.getTotalRows()).isEqualTo(550);
        assertThat(response.getImportedRows()).isEqualTo(550);
        assertThat(response.getFailedRows()).isZero();

        verify(studentEnrollmentRepository, times(1)).findBySemesterId(SEMESTER_ID);
        verify(studentRepository, times(1)).findByStudentCodeIn(anyCollection());

        ArgumentCaptor<List<Student>> studentsCaptor = ArgumentCaptor.forClass(List.class);
        verify(studentRepository).saveAll(studentsCaptor.capture());
        List<Student> savedStudents = studentsCaptor.getValue();
        assertThat(savedStudents).hasSize(550);
        assertThat(savedStudents.getFirst().getMiddleName()).isEqualTo("Nguyễn Thị Thu");
        assertThat(savedStudents.getFirst().getFirstName()).isEqualTo("Hương");

        ArgumentCaptor<List<StudentEnrollment>> enrollmentsCaptor = ArgumentCaptor.forClass(List.class);
        verify(studentEnrollmentRepository).saveAll(enrollmentsCaptor.capture());
        List<StudentEnrollment> savedEnrollments = enrollmentsCaptor.getValue();
        assertThat(savedEnrollments).hasSize(550);
        assertThat(savedEnrollments.get(0).getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(savedEnrollments.get(1).getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
    }

    @Test
    @DisplayName("[ESS-87] Import file Excel hỏng cấu trúc OOXML/ZIP -> Ném BusinessException")
    void importStudents_WhenCorruptedBytes_ShouldThrowBusinessException() {
        MockMultipartFile corrupted = new MockMultipartFile(
                "file",
                "broken.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "broken-zip-stream".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> studentService.importStudentsFromExcel(corrupted, SEMESTER_ID))
                .isInstanceOf(BusinessException.class);

        verify(studentRepository, never()).saveAll(any());
        verify(studentEnrollmentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-87] getRegistrationsByMssv hợp nhất student_registrations và student_enrollments cùng họ đệm/tên")
    void getRegistrationsByMssv_ShouldMergeAndIncludeNameParts() {
        Student student = Student.builder()
                .studentCode("4651050099")
                .fullName("Trần Minh Quân")
                .middleName("Trần Minh")
                .firstName("Quân")
                .className("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(46)
                .build();
        StudentEnrollment enrollment = StudentEnrollment.builder()
                .id(88L)
                .student(student)
                .studentCode("4651050099")
                .subjectCode("IT3011")
                .subjectName("Cấu trúc dữ liệu")
                .courseClassCode("K46_IT3011_01")
                .semesterId("HK1-2026-2027")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();

        when(registrationRepository.findByMssv("4651050099")).thenReturn(List.of());
        when(studentEnrollmentRepository.findByStudentCode("4651050099")).thenReturn(List.of(enrollment));

        List<StudentDTO> result = studentService.getRegistrationsByMssv("4651050099");

        assertThat(result).hasSize(1);
        assertEquals("Trần Minh", result.getFirst().getMiddleName());
        assertEquals("Quân", result.getFirst().getFirstName());
    }

    @Test
    @DisplayName("[ESS-87] Import nhanh CSV có ExamSession khớp mã môn -> Đồng bộ cả StudentRegistration")
    void importStudentsFromExcel_WhenExamSessionMatches_ShouldAlsoSaveStudentRegistrations() {
        String csvContent = "MSSV,Họ và tên,Mã học phần\n4651050001,Võ Thành Đạt,1050273\n";
        MockMultipartFile csvFile = new MockMultipartFile(
                "file",
                "sync_session.csv",
                "text/csv",
                csvContent.getBytes(StandardCharsets.UTF_8)
        );

        Subject subject = Subject.builder().subjectCode("1050273").subjectName("Lập trình cơ bản").build();
        ExamSession session = ExamSession.builder().id(10L).subject(subject).build();

        var selected = ExamSchedule.builder().id(7L).academicTerm("HK1-2026-2027").status("DRAFT").build();
        when(examScheduleRepository.findAll()).thenReturn(List.of(selected));
        when(examScheduleRepository.lockAndFetchScheduleState(7L)).thenReturn(java.util.Collections.singletonList(new Object[]{"DRAFT", false}));
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of());
        when(studentEnrollmentRepository.findBySemesterId("HK1-2026-2027")).thenReturn(List.of());
        when(subjectRepository.findBySubjectCode("1050273")).thenReturn(Optional.of(subject));
        when(examSessionRepository.findByExamScheduleId(7L)).thenReturn(List.of(session));

        int count = studentService.importStudentsFromExcel(csvFile);

        assertEquals(1, count);
        verify(studentRepository).saveAll(anyCollection());
        verify(studentEnrollmentRepository).saveAll(anyCollection());
        verify(registrationRepository).saveAll(anyCollection());
        verify(accountProvisioning).provision(anyCollection());
    }

    @Test
    @DisplayName("[ESS-88] getAllRegistrations tự động gắn cờ RETAKE cho sinh viên K45 import từ student_enrollments khi lớp học phần không ghi mã khóa")
    void getAllRegistrations_WhenImportedEnrollmentHasEarlierCohortWithoutCourseCohort_ShouldFlagRetake() {
        StudentRegistration k46One = StudentRegistration.builder()
                .id(1L)
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .build();
        StudentRegistration k46Two = StudentRegistration.builder()
                .id(2L)
                .mssv("4651050002")
                .fullName("Nguyễn Huỳnh Như")
                .classGroup("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .build();

        Student k45Student = Student.builder()
                .studentCode("4551050010")
                .fullName("Hoàng Văn Tuấn")
                .className("K45-CNTT")
                .faculty("Công nghệ thông tin")
                .cohortYear(45)
                .build();
        StudentEnrollment k45Enrollment = StudentEnrollment.builder()
                .id(6L)
                .student(k45Student)
                .studentCode("4551050010")
                .subjectCode("COMP101")
                .subjectName("Nhập môn lập trình")
                .courseClassCode("COMP101_01")
                .semesterId("2024.1")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();

        when(registrationRepository.findAll()).thenReturn(List.of(k46One, k46Two));
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of(k45Enrollment));

        List<StudentDTO> result = studentService.getAllRegistrations();

        StudentDTO k45Dto = result.stream()
                .filter(dto -> "4551050010".equals(dto.getMssv()))
                .findFirst()
                .orElseThrow();
        assertTrue(k45Dto.isRetake());
        assertEquals(EnrollmentType.RETAKE, k45Dto.getEnrollmentType());
        assertFalse(k45Dto.isAccelerated());
    }

    @Test
    @DisplayName("[ESS-50] Cập nhật thông tin sinh viên dự thi trong student_registrations và đồng bộ Student + StudentEnrollment")
    void updateRegistration_WhenRegistrationExists_ShouldUpdateAndSyncRelatedEntities() {
        Subject subject = Subject.builder().subjectCode("1050273").subjectName("Lập trình cơ bản").build();
        ExamSession session = ExamSession.builder().id(6L).subject(subject).build();
        StudentRegistration existingReg = StudentRegistration.builder()
                .id(10L)
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT")
                .major("Công nghệ Thông tin")
                .sbd("SBD-01")
                .seatNumber(1)
                .examSession(session)
                .build();
        Student existingStudent = Student.builder()
                .id(1L)
                .studentCode("4651050001")
                .fullName("Võ Thành Đạt")
                .className("K46A CNTT")
                .cohortYear(46)
                .build();
        StudentEnrollment existingEnrollment = StudentEnrollment.builder()
                .id(20L)
                .student(existingStudent)
                .studentCode("4651050001")
                .subjectCode("1050273")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();

        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt (Đã sửa)")
                .classGroup("K46B CNTT")
                .major("Kỹ thuật Phần mềm")
                .subjectCode("1050273")
                .sbd("SBD-09")
                .seatNumber(9)
                .enrollmentType(EnrollmentType.RETAKE)
                .note("Điều chỉnh thủ công")
                .build();

        when(registrationRepository.findById(10L)).thenReturn(Optional.of(existingReg));
        when(registrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentRepository.findByStudentCode("4651050001")).thenReturn(Optional.of(existingStudent));
        when(studentRepository.save(any(Student.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentEnrollmentRepository.findByStudentCode("4651050001")).thenReturn(List.of(existingEnrollment));
        when(studentEnrollmentRepository.save(any(StudentEnrollment.class))).thenAnswer(inv -> inv.getArgument(0));

        StudentDTO updated = studentService.updateRegistration(10L, request);

        assertEquals("Võ Thành Đạt (Đã sửa)", updated.getFullName());
        assertEquals("K46B CNTT", updated.getClassGroup());
        assertEquals("Kỹ thuật Phần mềm", updated.getMajor());
        assertEquals("SBD-09", updated.getSbd());
        assertEquals(9, updated.getSeatNumber());
        assertEquals(EnrollmentType.RETAKE, updated.getEnrollmentType());
        assertTrue(updated.isRetake());
        verify(registrationRepository).save(existingReg);
        verify(studentRepository).save(existingStudent);
        verify(studentEnrollmentRepository).save(existingEnrollment);
    }

    @Test
    @DisplayName("[ESS-50] Cập nhật thông tin sinh viên chỉ có trong student_enrollments -> Cập nhật thành công")
    void updateRegistration_WhenOnlyEnrollmentExists_ShouldUpdateEnrollmentAndStudent() {
        Student student = Student.builder()
                .id(2L)
                .studentCode("4651050009")
                .fullName("Nguyễn Minh A")
                .className("K46A CNTT")
                .cohortYear(46)
                .build();
        StudentEnrollment enrollment = StudentEnrollment.builder()
                .id(50L)
                .student(student)
                .studentCode("4651050009")
                .subjectCode("1050273")
                .subjectName("Lập trình cơ bản")
                .courseClassCode("IMPORT")
                .semesterId("2024.1")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();

        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050009")
                .fullName("Nguyễn Minh Anh")
                .classGroup("K46C CNTT")
                .subjectCode("1050273")
                .enrollmentType(EnrollmentType.COMPOSITE)
                .note("Học ghép")
                .build();

        when(registrationRepository.findById(50L)).thenReturn(Optional.empty());
        when(studentEnrollmentRepository.findById(50L)).thenReturn(Optional.of(enrollment));
        when(studentRepository.findByStudentCode("4651050009")).thenReturn(Optional.of(student));
        when(studentRepository.save(any(Student.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentEnrollmentRepository.save(any(StudentEnrollment.class))).thenAnswer(inv -> inv.getArgument(0));

        StudentDTO updated = studentService.updateRegistration(50L, request);

        assertEquals("Nguyễn Minh Anh", updated.getFullName());
        assertEquals("K46C CNTT", updated.getClassGroup());
        assertEquals(EnrollmentType.COMPOSITE, updated.getEnrollmentType());
        assertTrue(updated.isCrossEnrolled());
        assertEquals("Học ghép", updated.getNote());
    }

    @Test
    @DisplayName("[ESS-50] Cập nhật bản ghi không tồn tại -> Ném ResourceNotFoundException")
    void updateRegistration_WhenNotFound_ShouldThrowResourceNotFoundException() {
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651059999")
                .fullName("Không tồn tại")
                .build();

        when(registrationRepository.findById(999L)).thenReturn(Optional.empty());
        when(studentEnrollmentRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> studentService.updateRegistration(999L, request))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("[ESS-50] updateRegistration: ID trung o student_registrations nhung khac MSSV -> Khong ghi de ban ghi cua sinh vien khac")
    void updateRegistration_WhenIdBelongsToDifferentMssv_ShouldNotOverwriteOtherStudent() {
        StudentRegistration otherStudentReg = StudentRegistration.builder()
                .id(10L)
                .mssv("4651058888")
                .fullName("Sinh viên khác")
                .build();
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .build();

        when(registrationRepository.findById(10L)).thenReturn(Optional.of(otherStudentReg));
        when(studentEnrollmentRepository.findById(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> studentService.updateRegistration(10L, request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(registrationRepository, never()).save(any());
    }

    @Test
    @DisplayName("[ESS-50] updateRegistration: Chi ton tai StudentRegistration (khong co StudentEnrollment), trim blank class/major ve null va giu nguyen SBD/ghe da cap")
    void updateRegistration_WhenOnlyRegistrationExistsAndBlankOptionalFields_ShouldTrimToNullAndKeepSeatZero() {
        StudentRegistration reg = StudentRegistration.builder()
                .id(15L)
                .mssv("4651050001")
                .fullName("Tên cũ")
                .classGroup("K46A")
                .major("CNTT")
                .sbd("SBD-01")
                .seatNumber(5)
                .build();
        UpdateStudentRegistrationRequest request = UpdateStudentRegistrationRequest.builder()
                .mssv("  4651050001  ")
                .fullName("  Tên mới  ")
                .classGroup("   ")
                .major("")
                .sbd("   ")
                .seatNumber(0)
                .enrollmentType(EnrollmentType.ADVANCED)
                .note("  Học vượt  ")
                .build();

        when(registrationRepository.findById(15L)).thenReturn(Optional.of(reg));
        when(registrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentEnrollmentRepository.findByStudentCode("4651050001")).thenReturn(List.of());
        when(studentRepository.findByStudentCode("4651050001")).thenReturn(Optional.empty());

        StudentDTO updated = studentService.updateRegistration(15L, request);

        assertEquals("Tên mới", updated.getFullName());
        assertThat(updated.getClassGroup()).isNull();
        assertThat(updated.getMajor()).isNull();
        assertEquals("SBD-01", updated.getSbd());
        assertEquals(5, updated.getSeatNumber());
        assertTrue(updated.isAccelerated());
        assertEquals("Học vượt", updated.getNote());
    }
    @Test
    void repeatedSimpleImportDoesNotDuplicateASeatOrTouchPublishedSchedule() {
        String csv = "MSSV,Họ và tên,Mã học phần\n4651050001,Student Example,1050273\n";
        var file = new MockMultipartFile("file", "same.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        var subject = Subject.builder().subjectCode("1050273").subjectName("Synthetic subject").build();
        var student = Student.builder().studentCode("4651050001").fullName("Student Example").build();
        var prior = StudentRegistration.builder().mssv("4651050001").fullName("Student Example").sbd("Keep").build();
        var session = ExamSession.builder().id(11L).subject(subject).registrations(new ArrayList<>(List.of(prior))).build();
        var active = ExamSchedule.builder().id(9L).academicTerm(SEMESTER_ID).status("DRAFT").build();
        var older = ExamSchedule.builder().id(8L).academicTerm("older").status("PUBLISHED").build();

        when(examScheduleRepository.findAll()).thenReturn(List.of(active, older));
        when(examScheduleRepository.lockAndFetchScheduleState(9L)).thenReturn(java.util.Collections.singletonList(new Object[]{"DRAFT", false}));
        when(examSessionRepository.findByExamScheduleId(9L)).thenReturn(List.of(session));
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of(student));
        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(
                StudentEnrollment.builder().studentCode(student.getStudentCode()).subjectCode("1050273").build()));
        when(subjectRepository.findBySubjectCode("1050273")).thenReturn(Optional.of(subject));

        assertEquals(1, studentService.importStudentsFromExcel(file));
        assertEquals(1, studentService.importStudentsFromExcel(file));
        verify(studentEnrollmentRepository, never()).saveAll(anyCollection());
        verify(registrationRepository, never()).saveAll(anyCollection());
        verify(examSessionRepository, never()).findByExamScheduleId(8L);
        verify(accountProvisioning, times(2)).provision(org.mockito.ArgumentMatchers.argThat(rows -> rows.size() == 1 && rows.contains(student)));
        assertEquals("Keep", prior.getSbd());
    }

    @Test
    void simpleImportDoesNotSeatAnExistingIneligibleEnrollmentForTheDraftTerm() {
        String csv = "MSSV,Họ và tên,Mã học phần\n4651050001,Student Example,1050273\n";
        var file = new MockMultipartFile("file", "ineligible.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        var subject = Subject.builder().subjectCode("1050273").subjectName("Synthetic subject").build();
        var student = Student.builder().studentCode("4651050001").fullName("Student Example").build();
        var session = ExamSession.builder().id(11L).subject(subject).registrations(new ArrayList<>()).build();
        var draft = ExamSchedule.builder().id(9L).academicTerm(SEMESTER_ID).status("DRAFT").build();
        var ineligible = StudentEnrollment.builder().studentCode(" 4651050001 ").subjectCode("1050273")
                .semesterId(SEMESTER_ID).isEligible(false).build();
        when(examScheduleRepository.findAll()).thenReturn(List.of(draft));
        when(examScheduleRepository.lockAndFetchScheduleState(9L))
                .thenReturn(java.util.Collections.singletonList(new Object[]{"DRAFT", false}));
        when(examSessionRepository.findByExamScheduleId(9L)).thenReturn(List.of(session));
        when(studentRepository.findByStudentCodeIn(anyCollection())).thenReturn(List.of(student));
        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(ineligible));
        when(subjectRepository.findBySubjectCode("1050273")).thenReturn(Optional.of(subject));

        assertEquals(1, studentService.importStudentsFromExcel(file));

        verify(studentEnrollmentRepository).findBySemesterId(SEMESTER_ID);
        verify(studentEnrollmentRepository, never()).saveAll(anyCollection());
        verify(registrationRepository, never()).saveAll(anyCollection());
        assertFalse(ineligible.getIsEligible());
        assertTrue(session.getRegistrations().isEmpty());
    }

    @Test
    void staleDraftObjectDoesNotPermitSynchronizationWhenFreshLockedRowIsPublished() {
        String csv = "MSSV,Họ và tên,Mã học phần\n4651050001,Student Example,1050273\n";
        var file = new MockMultipartFile("file", "same.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        var cachedDraft = ExamSchedule.builder().id(9L).academicTerm(SEMESTER_ID).status("DRAFT").build();
        when(examScheduleRepository.findAll()).thenReturn(List.of(cachedDraft));
        when(examScheduleRepository.lockAndFetchScheduleState(9L))
                .thenReturn(java.util.Collections.singletonList(new Object[]{"PUBLISHED", true}));
        assertEquals(1, studentService.importStudentsFromExcel(file));
        verify(examSessionRepository, never()).findByExamScheduleId(9L);
        verify(registrationRepository, never()).saveAll(anyCollection());
        verify(studentEnrollmentRepository).saveAll(anyCollection());
        verify(accountProvisioning).provision(anyCollection());
    }

    @Test
    void managementProjectionMatchesLegacyGlobalMergeBeforeFilteringAndPaging() {
        var subject = Subject.builder().subjectCode("MH01").subjectName("Kiểm thử").build();
        var separateSubject = Subject.builder().subjectCode("MH02").subjectName("Đồ án").build();
        var firstTerm = ExamSchedule.builder().id(11L).academicTerm("2026.1").status("PUBLISHED").build();
        var secondTerm = ExamSchedule.builder().id(22L).academicTerm("2026.2").status("DRAFT").build();
        var locked = ExamSchedule.builder().id(33L).academicTerm("2026.2").status("LOCKED").build();
        var unknownTerm = ExamSchedule.builder().id(44L).academicTerm(null).status(null).build();
        var blankTerm = ExamSchedule.builder().id(55L).academicTerm(" ").status("ADJUSTED").build();
        var noTerm = ExamSchedule.builder().id(66L).academicTerm(null).status("REVIEW").build();
        var registrations = List.of(
                managementRegistration(1L, "46SV01", subject, firstTerm),
                managementRegistration(2L, "46SV01", subject, secondTerm),
                managementRegistration(3L, "46SV01", subject, locked),
                managementRegistration(4L, "46SV02", subject, unknownTerm),
                managementRegistration(5L, "46SV03", separateSubject, blankTerm),
                managementRegistration(6L, "46SV01", subject, noTerm));
        var student = Student.builder().id(10L).fullName("Nguyễn Văn An")
                .className("K46").faculty("Khoa Toán").cohortYear(46).build();
        var nullStudentFields = Student.builder().id(20L).fullName("Thiếu lớp và khoa").build();
        var enrollments = List.of(
                managementEnrollment(1L, "46SV01", "MH01", "2026.1", EnrollmentType.RETAKE, student),
                managementEnrollment(2L, "46SV01", "MH01", "2026.2", EnrollmentType.ADVANCED, student),
                managementEnrollment(3L, "46SV02", "MH01", "2026.3", EnrollmentType.COMPOSITE, student),
                managementEnrollment(4L, "46SV03", "MH02", "2026.4", EnrollmentType.RETAKE, student),
                managementEnrollment(5L, "46SV04", "MH02", "2026.4", EnrollmentType.REGULAR, nullStudentFields),
                managementEnrollment(6L, "46SV05", "MH02", "2026.4", EnrollmentType.REGULAR, null));
        when(registrationRepository.findAll()).thenReturn(registrations);
        when(studentEnrollmentRepository.findAll()).thenReturn(enrollments);
        var legacy = studentService.getAllRegistrations();
        when(registrationRepository.findManagementRows()).thenReturn(
                registrations.stream().map(StudentServiceTest::registrationProjection).toList());
        when(studentEnrollmentRepository.findManagementRows()).thenReturn(
                enrollments.stream().map(StudentServiceTest::enrollmentProjection).toList());

        mockBulkLookup(code -> null);
        var all = studentService.getManagementPage(null, null, null, PageRequest.of(0, 20));
        assertThat(all.getTotalElements()).isEqualTo(8);
        assertThat(all.getContent()).usingRecursiveComparison().ignoringFields("sbd", "seatNumber")
                .isEqualTo(legacy);
        assertThat(all.getContent()).extracting(StudentDTO::getSource)
                .containsExactly("REGISTRATION", "REGISTRATION", "REGISTRATION", "REGISTRATION",
                        "REGISTRATION", "REGISTRATION", "ENROLLMENT", "ENROLLMENT");
        assertThat(all.getContent()).extracting(StudentDTO::getEnrollmentType).containsExactly(
                EnrollmentType.RETAKE, EnrollmentType.ADVANCED, EnrollmentType.ADVANCED,
                EnrollmentType.COMPOSITE, EnrollmentType.RETAKE, EnrollmentType.REGULAR,
                EnrollmentType.REGULAR, EnrollmentType.REGULAR);
        var draft = all.getContent().get(1);
        assertThat(draft.getSbd()).isNull();
        assertThat(draft.getSeatNumber()).isZero();
        assertThat(draft.getId()).isEqualTo(2L);
        assertThat(draft.getRegistrationId()).isEqualTo(2L);
        assertThat(draft.getEnrollmentId()).isEqualTo(2L);
        assertThat(draft.getScheduleId()).isEqualTo(22L);
        assertThat(all.getContent().get(0).getSbd()).isEqualTo("SBD1");
        assertThat(all.getContent().get(2).getSbd()).isEqualTo("SBD3");
        assertThat(all.getContent().get(4).getSbd()).isEqualTo("SBD5");
        assertThat(all.getContent().get(3).getSemesterId()).isEqualTo("2026.3");
        assertThat(all.getContent().get(4).getSemesterId()).isEqualTo(" ");
        assertThat(all.getContent().get(5).getEnrollmentId()).isNull();
        assertThat(all.getContent().get(6).getClassGroup()).isNull();
        assertThat(all.getContent().get(6).getFaculty()).isNull();
        assertThat(all.getContent().get(7).getClassGroup()).isEqualTo("K46");
        assertThat(all.getContent().get(7).getFaculty()).isEqualTo("Khoa Toán");
        assertThat(registrations.get(1).getSbd()).isEqualTo("SBD2");

        var second = studentService.getManagementPage("  KIỂM THỬ ", " 2026.2 ",
                EnrollmentType.ADVANCED, PageRequest.of(1, 1));
        assertThat(second.getTotalElements()).isEqualTo(2);
        assertThat(second.getContent()).extracting(StudentDTO::getRegistrationId).containsExactly(3L);
        var distant = studentService.getManagementPage("46SV01", null, null,
                PageRequest.of(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThat(distant.getContent()).isEmpty();
        assertThat(distant.getTotalElements()).isEqualTo(4);
        assertThat(studentService.getManagementPage("not-found", null, null, PageRequest.of(0, 1))
                .getTotalElements()).isZero();
        verify(registrationRepository, times(1)).findAll();
        verify(studentEnrollmentRepository, times(1)).findAll();
        verify(subjectRepository, times(1)).findBySubjectCode("MH01");
        verify(subjectRepository, times(1)).findBySubjectCode("MH02");
        verifyNoMoreInteractions(subjectRepository);
    }

    @Test
    void managementNormalizationCachesKeepLegacyTieRulesAndNeverSurviveARequest() {
        var subject = Subject.builder().subjectCode("COL01").subjectName("Data").build();
        var schedule = ExamSchedule.builder().id(77L).academicTerm("2026.1").status("PUBLISHED").build();
        var one = managementRegistration(1L, "46000001", subject, schedule);
        var two = managementRegistration(2L, "47000002", subject, schedule);
        var three = managementRegistration(3L, "46000001", subject, schedule);
        one.setClassGroup("K46");
        one.setFullName("  Hoang   An ");
        one.setFaculty(" KHOA  A ");
        two.setClassGroup("K47");
        two.setFullName("  Hoang   An ");
        two.setFaculty("Khoa B");
        three.setClassGroup(null);
        three.setFullName(null);
        three.setFaculty(null);
        var records = List.of(one, two, three);
        when(registrationRepository.findAll()).thenReturn(records);
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of());
        when(registrationRepository.findManagementRows()).thenAnswer(invocation ->
                records.stream().map(StudentServiceTest::registrationProjection).toList());
        when(studentEnrollmentRepository.findManagementRows()).thenReturn(List.of());

        var legacy = studentService.getAllRegistrations();
        mockBulkLookup(code -> null);
        var first = studentService.getManagementPage(null, null, null, PageRequest.of(0, 20));
        assertThat(first.getContent()).usingRecursiveComparison().isEqualTo(legacy);
        // Same registration/student IDs across calls, changed raw text and classification inputs.
        one.setFullName("New Name");
        one.setClassGroup("K48");
        one.setFaculty("Khoa B");
        var updated = studentService.getAllRegistrations();
        var second = studentService.getManagementPage(null, null, null, PageRequest.of(0, 20));
        assertThat(second.getContent()).usingRecursiveComparison().isEqualTo(updated);
        assertThat(second.getContent().getFirst().getFirstName()).isEqualTo("Name");
        assertThat(second.getContent().getFirst().getCohort()).isEqualTo("K48");
        assertThat(second.getContent().getFirst().getFaculty()).isEqualTo("Khoa B");
        assertThat(first.getContent().getFirst().getFirstName()).isEqualTo("An");
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(second.getTotalElements()).isEqualTo(3);
        verify(subjectRepository, times(2)).findBySubjectCode("COL01");
        verifyNoMoreInteractions(subjectRepository);
    }

    @Test
    void managementOraclePreservesRawLookupKeysAmbiguousEnrollmentsAndVisibility() {
        // Repository answer intentionally models DB aliases; it does not establish native collation.
        String composed = "M\u00c301";
        String decomposed = "MA\u030301";
        var canonical = Subject.builder().subjectCode(composed).subjectName("Subject")
                .isGeneral(true).build();
        var other = Subject.builder().subjectCode("OTHER").subjectName("Other").build();
        var codes = java.util.Arrays.asList(composed, "ma01", composed + " ", decomposed,
                "OTHER", "MISSING", null, "   ");
        var published = ExamSchedule.builder().id(101L).academicTerm("2026.1").status("PUBLISHED").build();
        var draft = ExamSchedule.builder().id(102L).academicTerm("2026.1").status("DRAFT").build();
        var archived = ExamSchedule.builder().id(103L).academicTerm("2026.1").status("ARCHIVED").build();
        var records = new ArrayList<StudentRegistration>();
        for (int i = 0; i < codes.size(); i++) {
            var raw = Subject.builder().subjectCode(codes.get(i)).subjectName("Course").build();
            records.add(managementRegistration(i + 1L, "46SV01", raw,
                    i == 1 ? draft : i == 2 ? archived : published));
        }
        var student = Student.builder().id(99L).fullName("Student One").className("K46")
                .faculty("Khoa To\u00e1n").cohortYear(46).build();
        var enrollments = List.of(
                managementEnrollment(201L, "46SV01", composed, "2026.1", EnrollmentType.RETAKE, student),
                managementEnrollment(202L, "46SV01", composed, "2026.1", EnrollmentType.ADVANCED, student),
                managementEnrollment(203L, "46SV01", "ma01", "2026.2", EnrollmentType.COMPOSITE, student));
        when(registrationRepository.findAll()).thenReturn(records);
        when(studentEnrollmentRepository.findAll()).thenReturn(enrollments);
        when(registrationRepository.findManagementRows()).thenReturn(
                records.stream().map(StudentServiceTest::registrationProjection).toList());
        when(studentEnrollmentRepository.findManagementRows()).thenReturn(
                enrollments.stream().map(StudentServiceTest::enrollmentProjection).toList());
        when(subjectRepository.findBySubjectCode(any())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            if (code.equals("OTHER")) return Optional.of(other);
            if (code.equals("MISSING")) return Optional.empty();
            assertThat(code).isIn(composed, "ma01", composed + " ", decomposed);
            return Optional.of(canonical);
        });

        // Independent legacy DTO path is the baseline oracle; explicitly mask its hidden roster data.
        var expected = studentService.getAllRegistrations();
        assertThat(expected).extracting(StudentDTO::getId)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 201L, 202L, 203L);
        expected.stream().filter(dto -> !"PUBLISHED".equals(dto.getScheduleStatus())).forEach(dto -> {
            dto.setSbd(null);
            dto.setSeatNumber(0);
        });

        mockBulkLookup(code -> code.equals("MISSING") ? null : !code.equals("OTHER"));
        var actual = studentService.getManagementPage(null, null, null, PageRequest.of(0, 20));
        assertThat(actual.getTotalElements()).isEqualTo(11);
        assertThat(actual.getContent()).usingRecursiveComparison().isEqualTo(expected);
        assertThat(actual.getContent().subList(0, 8)).extracting(StudentDTO::getSubjectCode)
                .containsExactlyElementsOf(codes);
        assertThat(actual.getContent().subList(0, 8)).extracting(StudentDTO::getEnrollmentId)
                .containsOnlyNulls();
        assertThat(actual.getContent().subList(8, 11)).extracting(StudentDTO::getEnrollmentType)
                .containsExactly(EnrollmentType.RETAKE, EnrollmentType.ADVANCED, EnrollmentType.COMPOSITE);
        assertThat(actual.getContent().get(0).getSbd()).isEqualTo("SBD1");
        assertThat(actual.getContent().get(0).getSeatNumber()).isEqualTo(1);
        assertThat(actual.getContent().subList(1, 3)).extracting(StudentDTO::getSbd).containsOnlyNulls();
        assertThat(actual.getContent().subList(1, 3)).extracting(StudentDTO::getSeatNumber)
                .containsExactly(0, 0);
        assertThat(records.get(1).getSbd()).isEqualTo("SBD2");
        assertThat(records.get(2).getSbd()).isEqualTo("SBD3");

        // Capture lookup shape before another management request: exact raw keys, missing codes absent.
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Boolean>> lookup = ArgumentCaptor.forClass(Map.class);
        verify(flagClassifier).classifyManagementStudentDTOsWithGeneralFlags(any(), lookup.capture());
        assertThat(lookup.getValue()).containsOnlyKeys(composed, "ma01", composed + " ", decomposed, "OTHER");
        for (String alias : List.of(composed, "ma01", composed + " ", decomposed)) {
            assertThat(lookup.getValue().get(alias)).isTrue();
        }
        assertThat(lookup.getValue().get("OTHER")).isFalse();

        var filtered = studentService.getManagementPage("46sv01", "2026.1", null, PageRequest.of(1, 3));
        assertThat(filtered.getTotalElements()).isEqualTo(10);
        assertThat(filtered.getContent()).usingRecursiveComparison().isEqualTo(expected.subList(3, 6));
        for (String rawLookup : List.of(composed, "ma01", composed + " ", decomposed, "OTHER", "MISSING")) {
            verify(subjectRepository).findBySubjectCode(rawLookup);
        }
        verifyNoMoreInteractions(subjectRepository);
    }

    /**
     * Native provider contract is mocked deliberately: this verifies ordinal/parameter assembly and
     * result decoding, not DB equality/collation. The isolated MariaDB oracle covers the latter.
     */
    private List<List<String>> mockBulkLookup(Function<String, Boolean> resultForCode) {
        return mockBulkRows(codes -> {
            var rows = new ArrayList<Object>();
            for (int i = codes.size() - 1; i >= 0; i--) {
                Boolean flag = resultForCode.apply(codes.get(i));
                if (flag != null) rows.add(new Object[]{BigDecimal.valueOf(i), 1L, flag});
            }
            return rows;
        });
    }

    private List<List<String>> mockBulkRows(Function<List<String>, List<Object>> resultForBatch) {
        // Constructor injection is retained in the service; explicitly supply the mock persistence context.
        org.springframework.test.util.ReflectionTestUtils.setField(studentService, "entityManager", entityManager);
        List<List<String>> batches = new ArrayList<>();
        when(entityManager.createNativeQuery(anyString())).thenAnswer(create -> {
            String sql = create.getArgument(0);
            Query query = mock(Query.class);
            var bindings = new TreeMap<Integer, String>();
            when(query.setParameter(anyInt(), any())).thenAnswer(bind -> {
                Integer ordinal = bind.getArgument(0);
                String code = bind.getArgument(1);
                assertThat(bindings.put(ordinal, code)).isNull();
                return query;
            });
            when(query.getResultList()).thenAnswer(execute -> {
                List<String> codes = List.copyOf(bindings.values());
                assertThat(codes).isNotEmpty();
                assertThat(codes.size()).isLessThanOrEqualTo(200);
                assertThat(codes).doesNotHaveDuplicates().allMatch(code -> !code.isBlank());
                var select = Pattern.compile(
                        "(?is)\\bselect\\s+(\\d+)\\s+as\\s+lookup_ordinal\\s*,\\s*s\\.id\\s*,"
                                + "\\s*s\\.is_general\\s+from\\s+subjects\\s+s\\s+where"
                                + "\\s+s\\.subject_code\\s*=\\s*\\?(\\d+)"
                ).matcher(sql);
                int expectedOrdinal = 0;
                while (select.find()) {
                    assertThat(Integer.parseInt(select.group(1))).isEqualTo(expectedOrdinal);
                    assertThat(Integer.parseInt(select.group(2))).isEqualTo(expectedOrdinal + 1);
                    assertThat(bindings).containsKey(expectedOrdinal + 1);
                    expectedOrdinal++;
                }
                assertThat(expectedOrdinal).isEqualTo(codes.size());
                for (String code : codes) {
                    assertThat(sql).doesNotContain(code);
                }
                batches.add(codes);
                return resultForBatch.apply(codes);
            });
            return query;
        });
        return batches;
    }

    private void stubRawManagementRecords(List<String> codes) {
        var schedule = ExamSchedule.builder().id(901L).academicTerm("2026.1").status("PUBLISHED").build();
        var rows = new ArrayList<Object[]>();
        for (int i = 0; i < codes.size(); i++) {
            Subject subject = Subject.builder().subjectCode(codes.get(i)).subjectName("Raw code").build();
            rows.add(registrationProjection(managementRegistration(i + 1L, "46SV01", subject, schedule)));
        }
        when(registrationRepository.findManagementRows()).thenReturn(rows);
        when(studentEnrollmentRepository.findManagementRows()).thenReturn(List.of());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100, 200, 201, 401})
    void managementBulkLookupBatchesPreserveDistinctRawInputAndProviderOrdinals(int distinctCount) {
        var distinct = new ArrayList<String>();
        for (int i = 0; i < distinctCount; i++) {
            // Distinct raw aliases of the same database subject straddle adjacent chunks.
            distinct.add(i == 0 ? "RAW-ALIAS" : i == 200 ? "raw-alias " : "RAW-" + i);
        }
        var inputs = new ArrayList<>(distinct);
        inputs.add(distinct.getFirst());
        inputs.add(null);
        inputs.add(" \t ");
        stubRawManagementRecords(inputs);

        List<List<String>> batches = mockBulkRows(codes -> {
            var rows = new ArrayList<Object>();
            for (int ordinal = codes.size() - 1; ordinal >= 0; ordinal--) {
                // Same subject ID is legal for different raw aliases, including across chunks.
                String code = codes.get(ordinal);
                Object flag = code.startsWith("raw-alias") || code.equals("RAW-ALIAS")
                        ? (Object) new byte[]{1}
                        : switch (ordinal % 4) {
                            case 0 -> Boolean.FALSE;
                            case 1 -> BigDecimal.ONE;
                            case 2 -> 0L;
                            default -> new byte[]{1};
                        };
                rows.add(new Object[]{BigDecimal.valueOf(ordinal), 111L, flag});
            }
            return rows;
        });

        var page = studentService.getManagementPage(null, null, null, PageRequest.of(0, inputs.size()));
        assertThat(page.getTotalElements()).isEqualTo(inputs.size());
        assertThat(page.getContent()).extracting(StudentDTO::getSubjectCode)
                .containsExactlyElementsOf(inputs);
        assertThat(batches).hasSize((distinctCount + 199) / 200);
        assertThat(batches.stream().flatMap(List::stream).toList()).containsExactlyElementsOf(distinct);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Boolean>> lookup = ArgumentCaptor.forClass(Map.class);
        verify(flagClassifier).classifyManagementStudentDTOsWithGeneralFlags(any(), lookup.capture());
        var flags = lookup.getValue();
        assertThat(flags).hasSize(distinctCount);
        for (int index = 0; index < distinctCount; index++) {
            String code = distinct.get(index);
            boolean flag = index == 0 || index == 200 || (index % 200) % 2 != 0;
            assertThat(flags.get(code)).as("flag for raw key %s", code).isEqualTo(flag);
        }
        verifyNoMoreInteractions(subjectRepository);
    }

    @Test
    void managementBulkLookupOmitsMissingRowsAndDoesNotQueryForOnlyBlankCodes() {
        stubRawManagementRecords(java.util.Arrays.asList("RAW-MISSING", "RAW-PRESENT", "", null));
        List<List<String>> batches = mockBulkRows(codes -> Collections.singletonList(
                new Object[]{1, 77L, new byte[]{0}}));
        var page = studentService.getManagementPage(null, null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(4);
        assertThat(batches).containsExactly(List.of("RAW-MISSING", "RAW-PRESENT"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Boolean>> lookup = ArgumentCaptor.forClass(Map.class);
        verify(flagClassifier).classifyManagementStudentDTOsWithGeneralFlags(any(), lookup.capture());
        assertThat(lookup.getValue()).containsExactlyEntriesOf(Map.of("RAW-PRESENT", false));
        verifyNoMoreInteractions(subjectRepository);
    }

    @Test
    void managementBulkLookupWithNoNonblankCodeDoesNotIssueNativeSql() {
        stubRawManagementRecords(java.util.Arrays.asList("", null, " \u2003 "));
        var page = studentService.getManagementPage(null, null, null, PageRequest.of(0, 10));
        assertThat(page.getTotalElements()).isEqualTo(3);
        verifyNoMoreInteractions(entityManager, subjectRepository);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Boolean>> lookup = ArgumentCaptor.forClass(Map.class);
        verify(flagClassifier).classifyManagementStudentDTOsWithGeneralFlags(any(), lookup.capture());
        assertThat(lookup.getValue()).isEmpty();
    }

    static Stream<Arguments> invalidManagementBulkRows() {
        return Stream.of(
                Arguments.of("duplicate ordinal", List.of(new Object[]{0, 11L, true},
                        new Object[]{0L, 11L, false})),
                Arguments.of("fractional ordinal", Collections.singletonList(
                        new Object[]{new BigDecimal("0.1"), 11L, true})),
                Arguments.of("out-of-range ordinal", Collections.singletonList(new Object[]{1L, 11L, true})),
                Arguments.of("negative ordinal", Collections.singletonList(new Object[]{-1, 11L, true})),
                Arguments.of("overflow ordinal", Collections.singletonList(
                        new Object[]{new BigDecimal("4294967296"), 11L, true})),
                Arguments.of("null ordinal", Collections.singletonList(new Object[]{null, 11L, true})),
                Arguments.of("null subject identity", Collections.singletonList(new Object[]{0, null, true})),
                Arguments.of("negative subject identity", Collections.singletonList(new Object[]{0, -11L, true})),
                Arguments.of("fractional subject identity", Collections.singletonList(new Object[]{0, new BigDecimal("1.5"), true})),
                Arguments.of("null flag", Collections.singletonList(new Object[]{0, 11L, null})),
                Arguments.of("invalid numeric flag", Collections.singletonList(new Object[]{0, 11L, 2})),
                Arguments.of("fractional flag", Collections.singletonList(
                        new Object[]{0, 11L, new BigDecimal("0.5")})),
                Arguments.of("invalid byte value", Collections.singletonList(new Object[]{0, 11L, new byte[]{2}})),
                Arguments.of("invalid byte length", Collections.singletonList(
                        new Object[]{0, 11L, new byte[]{0, 1}})),
                Arguments.of("invalid string flag", Collections.singletonList(new Object[]{0, 11L, "true"})),
                Arguments.of("malformed row", Collections.singletonList(new Object[]{0, 11L})),
                Arguments.of("null row", Collections.singletonList(null))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidManagementBulkRows")
    void managementBulkLookupFailsClosedOnMalformedProviderResult(String description, List<Object> rows) {
        stubRawManagementRecords(List.of("RAW-01"));
        mockBulkRows(codes -> rows);
        assertThatThrownBy(() -> studentService.getManagementPage(null, null, null, PageRequest.of(0, 10)))
                .as(description).isInstanceOfAny(IllegalStateException.class, NonUniqueResultException.class);
        verify(flagClassifier, never()).classifyManagementStudentDTOsWithGeneralFlags(any(), any());
        verifyNoMoreInteractions(subjectRepository);
    }

    private static StudentRegistration managementRegistration(long id, String mssv, Subject subject, ExamSchedule schedule) {
        return StudentRegistration.builder().id(id).mssv(mssv).fullName("Nguyễn Văn An").classGroup("K46")
                .faculty("Khoa Toán").major("Toán").examSession(ExamSession.builder()
                        .subject(subject).examSchedule(schedule).build())
                .sbd("SBD" + id).seatNumber((int) id).build();
    }

    private static StudentEnrollment managementEnrollment(long id, String code, String subject,
                                                          String semester, EnrollmentType type, Student student) {
        return StudentEnrollment.builder().id(id).studentCode(code).subjectCode(subject).subjectName("Môn " + subject)
                .semesterId(semester).courseClassCode("K46").subjectFaculty("Khoa Toán").enrollmentType(type)
                .flagReason("Explicit " + type).isManuallyOverridden(true).student(student).build();
    }

    private static Object[] registrationProjection(StudentRegistration row) {
        var session = row.getExamSession();
        var schedule = session.getExamSchedule();
        return new Object[]{row.getId(), row.getMssv(), row.getFullName(), row.getClassGroup(), row.getFaculty(),
                row.getMajor(), session.getSubject().getSubjectCode(), session.getSubject().getSubjectName(),
                schedule.getAcademicTerm(), schedule.getId(), schedule.getStatus(), row.getSbd(), row.getSeatNumber()};
    }

    private static Object[] enrollmentProjection(StudentEnrollment row) {
        var s = row.getStudent();
        return new Object[]{row.getId(), row.getStudentCode(), row.getSubjectCode(), row.getSubjectName(),
                row.getSemesterId(), row.getCourseClassCode(), row.getSubjectFaculty(), row.getEnrollmentType(),
                row.getFlagReason(), s == null ? null : s.getId(), s == null ? null : s.getFullName(),
                s == null ? null : s.getMiddleName(), s == null ? null : s.getFirstName(),
                s == null ? null : s.getClassName(), s == null ? null : s.getFaculty(),
                s == null ? null : s.getCohortYear()};
    }


    @Test
    void managementCompactIndexPreservesAmbiguityAndLegacyKeyCollisions() {
        var p = ExamSchedule.builder().id(1L).academicTerm("T1").status("PUBLISHED").build();
        var q = ExamSchedule.builder().id(2L).academicTerm("T2").status("PUBLISHED").build();
        var n = ExamSchedule.builder().id(3L).academicTerm(null).status("PUBLISHED").build();
        var b = ExamSchedule.builder().id(4L).academicTerm(" ").status("PUBLISHED").build();
        var pipe = ExamSchedule.builder().id(5L).academicTerm("X|Y").status("PUBLISHED").build();
        var s = Subject.builder().subjectCode("SUB").subjectName("Course").build();
        var c = Subject.builder().subjectCode("COURSE").subjectName("Course").build();
        var regs = List.of(
                managementRegistration(1L, "S1", s, p),
                managementRegistration(2L, "S1", s, q),
                managementRegistration(3L, "S1", s, n),
                managementRegistration(4L, "S2", s, b),
                managementRegistration(5L, "S3", s, n),
                managementRegistration(6L, "A_B", c, p),
                managementRegistration(7L, "S4", c, pipe));
        var student = Student.builder().id(99L).fullName("Student One").className("K46")
                .faculty("An").cohortYear(46).build();
        var enrollments = List.of(
                managementEnrollment(101L, "S1", "SUB", "T1", EnrollmentType.RETAKE, student),
                managementEnrollment(102L, " s1 ", "sub ", " t1 ", EnrollmentType.ADVANCED, student),
                managementEnrollment(103L, "S1", "SUB", "T1", EnrollmentType.COMPOSITE, student),
                managementEnrollment(104L, "S1", "SUB", "T2", EnrollmentType.RETAKE, student),
                managementEnrollment(105L, "S2", "SUB", "T3", EnrollmentType.COMPOSITE, student),
                managementEnrollment(106L, "S3", "SUB", "T3", EnrollmentType.ADVANCED, student),
                managementEnrollment(107L, "S4", "COURSE|X", "Y", EnrollmentType.RETAKE, student),
                managementEnrollment(108L, "S4", "COURSE", "X|Y", EnrollmentType.ADVANCED, student),
                managementEnrollment(109L, "A", "B_COURSE", "T1", EnrollmentType.COMPOSITE, student));
        when(registrationRepository.findAll()).thenReturn(regs);
        when(studentEnrollmentRepository.findAll()).thenReturn(enrollments);
        when(registrationRepository.findManagementRows()).thenReturn(
                regs.stream().map(StudentServiceTest::registrationProjection).toList());
        when(studentEnrollmentRepository.findManagementRows()).thenReturn(
                enrollments.stream().map(StudentServiceTest::enrollmentProjection).toList());
        mockBulkLookup(code -> null);

        var legacy = studentService.getAllRegistrations();
        var page = studentService.getManagementPage(null, null, null, PageRequest.of(0, 30));
        assertThat(page.getTotalElements()).isEqualTo(12);
        assertThat(page.getContent()).usingRecursiveComparison().isEqualTo(legacy);
        assertThat(page.getContent()).extracting(StudentDTO::getId)
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 101L, 102L, 103L, 107L, 108L);
        assertThat(page.getContent().subList(0, 7)).extracting(StudentDTO::getEnrollmentId)
                .containsExactly(null, 104L, null, 105L, 106L, 109L, null);
        assertThat(page.getContent().get(3).getSemesterId()).isEqualTo(" ");
        assertThat(page.getContent().get(4).getSemesterId()).isEqualTo("T3");
        assertThat(page.getContent().get(1).getNote()).isEqualTo("Explicit RETAKE");
        assertThat(page.getContent().get(3).getNote()).isEqualTo("Explicit COMPOSITE");
        assertThat(page.getContent().get(4).getNote()).isEqualTo("Explicit ADVANCED");
        assertThat(page.getContent().get(5).isCrossEnrolled()).isTrue();
        assertThat(page.getContent().get(1).isRetake()).isTrue();
        assertThat(page.getContent().get(4).isAccelerated()).isTrue();
    }


    @Test
    void managementFacultyAggregationPreservesHashMapTiesAndLegacyClassifier() {
        assertThat("an".hashCode()).isEqualTo("c0".hashCode());
        var classifier = new StudentFlagClassifier(46);
        for (boolean reverse : List.of(false, true)) {
            String first = reverse ? "c0" : "an";
            String second = reverse ? "an" : "c0";
            var legacy = facultyTieRows(first, second);
            var management = facultyTieRows(first, second);
            classifier.classifyStudentDTOs(legacy, Map.of());
            classifier.classifyManagementStudentDTOsWithGeneralFlags(management, Map.of());
            assertThat(management).usingRecursiveComparison().isEqualTo(legacy);
            // The legacy HashMap.merge/default encounter traversal decides an equal-count tie.
            // In particular, the colliding second key is visited first on JDK 25.
            var tieCounts = new java.util.HashMap<String, Integer>();
            tieCounts.merge(first, 1, Integer::sum);
            tieCounts.merge(second, 1, Integer::sum);
            String host = tieCounts.entrySet().stream().max(Map.Entry.comparingByValue())
                    .orElseThrow().getKey();
            assertThat(management.get(0).getEnrollmentType()).isEqualTo(
                    host.equals(first) ? EnrollmentType.REGULAR : EnrollmentType.COMPOSITE);
            assertThat(management.get(1).getEnrollmentType()).isEqualTo(
                    host.equals(second) ? EnrollmentType.REGULAR : EnrollmentType.COMPOSITE);
            assertThat(management.subList(0, 2)).extracting(StudentDTO::getEnrollmentType)
                    .containsExactlyInAnyOrder(EnrollmentType.REGULAR, EnrollmentType.COMPOSITE);
            assertThat(management.get(2).getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
            assertThat(management.get(3).getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
            assertThat(management.get(3).isAccelerated()).isTrue();
            assertThat(management.get(3).isCrossEnrolled()).isTrue();
        }
    }

    private static List<StudentDTO> facultyTieRows(String first, String second) {
        var rows = new ArrayList<StudentDTO>();
        rows.add(StudentDTO.builder().id(1L).subjectCode("RAW").faculty(first).cohort("K46").build());
        rows.add(StudentDTO.builder().id(2L).subjectCode("RAW").faculty(second).cohort("K46").build());
        rows.add(StudentDTO.builder().id(3L).subjectCode("raw").faculty(second).cohort("K46").build());
        rows.add(StudentDTO.builder().id(4L).subjectCode("raw").faculty(second).cohort("K47")
                .isRetake(true).isAccelerated(true).isCrossEnrolled(true).build());
        rows.add(StudentDTO.builder().id(5L).subjectCode(null).faculty("Khoa " + first).cohort("K46").build());
        rows.add(StudentDTO.builder().id(6L).subjectCode(" ").faculty(second).cohort("K46").build());
        rows.add(StudentDTO.builder().id(7L).subjectCode(" ").faculty(null).cohort(null).build());
        // Many colliding/default-capacity buckets exercise resize and tie traversal independently
        // of lexical sort, insertion-order maps, or a pre-sized inner frequency table.
        for (int i = 0; i < 32; i++) {
            rows.add(StudentDTO.builder().id(100L + i).subjectCode("OTHER")
                    .faculty("faculty-" + i).cohort(i % 2 == 0 ? "K46" : "K47").build());
        }
        return rows;
    }

}
