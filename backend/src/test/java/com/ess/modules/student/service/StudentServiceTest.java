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
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentServiceTest {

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

}
