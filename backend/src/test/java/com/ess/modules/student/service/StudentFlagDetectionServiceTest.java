package com.ess.modules.student.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.FlagDetectionSummaryResponse;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.impl.StudentFlagDetectionServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentFlagDetectionServiceTest {

    @Mock
    private StudentEnrollmentRepository studentEnrollmentRepository;

    @Spy
    private StudentFlagClassifier flagClassifier = new StudentFlagClassifier();

    @Spy
    private StudentMapper studentMapper = new StudentMapper();

    @InjectMocks
    private StudentFlagDetectionServiceImpl flagDetectionService;

    private static final String SEMESTER_ID = "2024.1";

    private Student createStudent(String code, String className, String faculty, Integer cohort) {
        return Student.builder()
                .id(1L)
                .studentCode(code)
                .fullName("Nguyễn Văn Test")
                .className(className)
                .faculty(faculty)
                .cohortYear(cohort)
                .build();
    }

    private StudentEnrollment createEnrollment(Long id, Student student, String subjectCode, String courseClassCode, String subjectFaculty) {
        return StudentEnrollment.builder()
                .id(id)
                .student(student)
                .studentCode(student.getStudentCode())
                .subjectCode(subjectCode)
                .subjectName("Môn học " + subjectCode)
                .courseClassCode(courseClassCode)
                .subjectFaculty(subjectFaculty)
                .semesterId(SEMESTER_ID)
                .enrollmentType(EnrollmentType.REGULAR)
                .isManuallyOverridden(false)
                .build();
    }

    @Test
    @DisplayName("[ESS-59] Case 1: Sinh viên K44 đăng ký môn của K45 -> Tự động gắn cờ RETAKE và tạo đúng flagReason")
    void detectFlags_WhenStudentOlderThanTargetCourse_ShouldFlagRetake() {
        Student student = createStudent("440001", "K44-CNTT", "Khoa Công nghệ Thông tin", 44);
        StudentEnrollment enrollment = createEnrollment(1L, student, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(enrollment));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(enrollment.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(enrollment.getFlagReason()).contains("K44").contains("K45").contains("học lại");
        assertThat(response.getRetakeCount()).isEqualTo(1);
        verify(studentEnrollmentRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("[ESS-59] Case 2: Sinh viên K46 đăng ký môn của K44 -> Tự động gắn cờ ADVANCED và tạo đúng flagReason")
    void detectFlags_WhenStudentYoungerThanTargetCourse_ShouldFlagAdvanced() {
        Student student = createStudent("460001", "K46-CNTT", "Khoa Công nghệ Thông tin", 46);
        StudentEnrollment enrollment = createEnrollment(2L, student, "IT3020", "K44_CSDL", "Khoa Công nghệ Thông tin");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(enrollment));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(enrollment.getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
        assertThat(enrollment.getFlagReason()).contains("K46").contains("K44").contains("học vượt");
        assertThat(response.getAdvancedCount()).isEqualTo(1);
        verify(studentEnrollmentRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("[ESS-59] Case 3: Sinh viên Khoa Kinh tế đăng ký lớp Tin học của Khoa CNTT -> Gắn cờ COMPOSITE")
    void detectFlags_WhenStudentFacultyDiffersFromSubjectFaculty_ShouldFlagComposite() {
        Student student = createStudent("450001", "K45-QTKD", "Khoa Kinh tế", 45);
        StudentEnrollment enrollment = createEnrollment(3L, student, "IT1001", "K45_TINDC", "Khoa Công nghệ Thông tin");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(enrollment));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(enrollment.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(enrollment.getFlagReason()).contains("học ghép");
        assertThat(response.getCompositeCount()).isEqualTo(1);
        verify(studentEnrollmentRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("[ESS-59] Case 4: Sinh viên K45 học đúng môn K45 cùng Khoa -> Giữ nguyên cờ REGULAR")
    void detectFlags_WhenSameCohortAndSameFaculty_ShouldKeepRegular() {
        Student student = createStudent("450001", "K45-CNTT", "Khoa Công nghệ Thông tin", 45);
        StudentEnrollment enrollment = createEnrollment(4L, student, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(enrollment));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(enrollment.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(response.getRegularCount()).isEqualTo(1);
        verify(studentEnrollmentRepository).saveAll(anyList());
    }

    @Test
    @DisplayName("[ESS-59] Case 5: Bản ghi đã có isManuallyOverridden = true -> Thuật toán không được tự ý ghi đè")
    void detectFlags_WhenManuallyOverridden_ShouldNotOverwrite() {
        Student student = createStudent("440001", "K44-CNTT", "Khoa Công nghệ Thông tin", 44);
        StudentEnrollment enrollment = createEnrollment(5L, student, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin");
        enrollment.setEnrollmentType(EnrollmentType.COMPOSITE);
        enrollment.setIsManuallyOverridden(true);
        enrollment.setFlagReason("Cán bộ Khảo thí gán cờ học ghép đặc cách");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(enrollment));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(enrollment.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(enrollment.getFlagReason()).isEqualTo("Cán bộ Khảo thí gán cờ học ghép đặc cách");
        assertThat(response.getManuallyOverriddenCount()).isEqualTo(1);
    }

    @Test
    void mvcOverrideRejectsAnEnrollmentFromDifferentTermWithoutMutation() {
        Student student = createStudent("450001", "K45-CNTT", "CNTT", 45);
        StudentEnrollment wrongTerm = createEnrollment(65L, student, "IT3011", "K45_TOANCC", "CNTT");
        StudentEnrollment rightTerm = createEnrollment(66L, student, "IT3011", "K45_TOANCC", "CNTT");
        rightTerm.setSemesterId("2024.2");
        var request = OverrideFlagRequest.builder().enrollmentType(EnrollmentType.RETAKE).reason("test").build();
        when(studentEnrollmentRepository.findById(65L)).thenReturn(Optional.of(wrongTerm));
        when(studentEnrollmentRepository.findById(66L)).thenReturn(Optional.of(rightTerm));
        when(studentEnrollmentRepository.save(rightTerm)).thenReturn(rightTerm);
        assertThatThrownBy(() -> flagDetectionService.overrideFlag(65L, "2024.2", request))
                .isInstanceOf(BusinessException.class);
        assertThat(wrongTerm.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(wrongTerm.getIsManuallyOverridden()).isFalse();
        verify(studentEnrollmentRepository, never()).save(wrongTerm);
        assertThat(flagDetectionService.overrideFlag(66L, "2024.2", request).getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        verify(studentEnrollmentRepository).save(rightTerm);
    }

    @Test
    @DisplayName("[ESS-59] Case 6: Cán bộ Khảo thí gọi API override cờ -> Cập nhật thành công và đổi isManuallyOverridden = true")
    void overrideFlag_WhenValid_ShouldUpdateFlagAndSetOverriddenTrue() {
        Student student = createStudent("450001", "K45-CNTT", "Khoa Công nghệ Thông tin", 45);
        StudentEnrollment enrollment = createEnrollment(6L, student, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin");

        when(studentEnrollmentRepository.findById(6L)).thenReturn(Optional.of(enrollment));
        when(studentEnrollmentRepository.save(any(StudentEnrollment.class))).thenAnswer(i -> i.getArgument(0));

        OverrideFlagRequest request = OverrideFlagRequest.builder()
                .enrollmentType(EnrollmentType.RETAKE)
                .reason("Điều chỉnh thủ công do sinh viên nộp đơn bảo lưu và học lại")
                .build();

        StudentEnrollmentResponse result = flagDetectionService.overrideFlag(6L, request);

        assertThat(result.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(result.getFlagReason()).isEqualTo("Điều chỉnh thủ công do sinh viên nộp đơn bảo lưu và học lại");
        assertThat(result.getIsManuallyOverridden()).isTrue();
        verify(studentEnrollmentRepository).save(enrollment);
    }

    @Test
    @DisplayName("[ESS-59] Case 7: SemesterId không tồn tại hoặc không có dữ liệu -> Trả về totalProcessed = 0")
    void detectFlags_WhenSemesterEmpty_ShouldReturnZeroProcessed() {
        when(studentEnrollmentRepository.findBySemesterId("EMPTY_SEMESTER")).thenReturn(Collections.emptyList());

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments("EMPTY_SEMESTER");

        assertThat(response.getTotalProcessed()).isZero();
        assertThat(response.getRegularCount()).isZero();
        assertThat(response.getRetakeCount()).isZero();
        verify(studentEnrollmentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("[ESS-59] Case 8: Kiểm tra tính toán chính xác số lượng thống kê từng loại cờ trong FlagDetectionSummaryResponse")
    void detectFlags_WhenMultipleCases_ShouldCalculateAccurateSummary() {
        Student s1 = createStudent("440001", "K44-CNTT", "Khoa Công nghệ Thông tin", 44);
        Student s2 = createStudent("460001", "K46-CNTT", "Khoa Công nghệ Thông tin", 46);
        Student s3 = createStudent("450001", "K45-QTKD", "Khoa Kinh tế", 45);
        Student s4 = createStudent("450002", "K45-CNTT", "Khoa Công nghệ Thông tin", 45);

        List<StudentEnrollment> enrollments = new ArrayList<>(List.of(
                createEnrollment(1L, s1, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin"), // RETAKE
                createEnrollment(2L, s2, "IT3011", "K44_TOANCC", "Khoa Công nghệ Thông tin"), // ADVANCED
                createEnrollment(3L, s3, "IT1001", "K45_TINDC", "Khoa Công nghệ Thông tin"),  // COMPOSITE
                createEnrollment(4L, s4, "IT3011", "K45_TOANCC", "Khoa Công nghệ Thông tin")  // REGULAR
        ));

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(enrollments);

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(response.getTotalProcessed()).isEqualTo(4);
        assertThat(response.getRetakeCount()).isEqualTo(1);
        assertThat(response.getAdvancedCount()).isEqualTo(1);
        assertThat(response.getCompositeCount()).isEqualTo(1);
        assertThat(response.getRegularCount()).isEqualTo(1);
        verify(studentEnrollmentRepository).saveAll(enrollments);
    }

    @Test
    @DisplayName("[ESS-59] Case 9: Lấy danh sách special cases theo loại cờ cụ thể có phân trang")
    void getSpecialCases_WhenFilterByType_ShouldCallFindBySemesterIdAndEnrollmentType() {
        Student student = createStudent("440001", "K44-CNTT", "Khoa CNTT", 44);
        StudentEnrollment enrollment = createEnrollment(1L, student, "IT3011", "K45_TOANCC", "Khoa CNTT");
        enrollment.setEnrollmentType(EnrollmentType.RETAKE);

        Pageable pageable = PageRequest.of(0, 10);
        Page<StudentEnrollment> page = new PageImpl<>(List.of(enrollment), pageable, 1);

        when(studentEnrollmentRepository.findBySemesterIdAndEnrollmentType(SEMESTER_ID, EnrollmentType.RETAKE, pageable))
                .thenReturn(page);

        PageResponse<StudentEnrollmentResponse> result = flagDetectionService.getSpecialCases(SEMESTER_ID, EnrollmentType.RETAKE, pageable);

        assertThat(result.getItems()).hasSize(1);
        assertThat(result.getItems().getFirst().getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(result.getTotalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-59] Case 10: Lấy danh sách tất cả special cases (khác REGULAR) khi type == null có phân trang")
    void getSpecialCases_WhenTypeNull_ShouldCallFindBySemesterIdAndEnrollmentTypeNotRegular() {
        Student student = createStudent("440001", "K44-CNTT", "Khoa CNTT", 44);
        StudentEnrollment enrollment = createEnrollment(1L, student, "IT3011", "K45_TOANCC", "Khoa CNTT");
        enrollment.setEnrollmentType(EnrollmentType.RETAKE);

        Pageable pageable = PageRequest.of(0, 10);
        Page<StudentEnrollment> page = new PageImpl<>(List.of(enrollment), pageable, 1);

        when(studentEnrollmentRepository.findBySemesterIdAndEnrollmentTypeNot(SEMESTER_ID, EnrollmentType.REGULAR, pageable))
                .thenReturn(page);

        PageResponse<StudentEnrollmentResponse> result = flagDetectionService.getSpecialCases(SEMESTER_ID, null, pageable);

        assertThat(result.getItems()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-59] Case 11: Override cờ với ID không tồn tại -> Ném BusinessException")
    void overrideFlag_WhenIdNotFound_ShouldThrowBusinessException() {
        when(studentEnrollmentRepository.findById(999L)).thenReturn(Optional.empty());

        OverrideFlagRequest request = OverrideFlagRequest.builder()
                .enrollmentType(EnrollmentType.RETAKE)
                .reason("Test not found")
                .build();

        assertThatThrownBy(() -> flagDetectionService.overrideFlag(999L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Không tìm thấy bản ghi đăng ký học phần với ID: 999");
    }

    @Test
    @DisplayName("[ESS-59] Case 12: Override cờ với EnrollmentType = null -> Ném BusinessException")
    void overrideFlag_WhenTypeNull_ShouldThrowBusinessException() {
        OverrideFlagRequest request = OverrideFlagRequest.builder()
                .enrollmentType(null)
                .reason("Reason")
                .build();

        assertThatThrownBy(() -> flagDetectionService.overrideFlag(1L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Loại cờ đăng ký không được để trống");
    }

    @Test
    @DisplayName("[ESS-59] Case 13: Xử lý trích xuất cohort linh hoạt từ nhiều định dạng lớp học phần và MSSV")
    void detectFlags_WhenClassNamesHaveDiverseFormats_ShouldExtractCorrectCohorts() {
        Student s1 = createStudent("20210001", "CNTT1-K44", "Khoa CNTT", null);
        Student s2 = createStudent("20230002", "K46-CNTT", "Khoa CNTT", 46);

        StudentEnrollment e1 = createEnrollment(1L, s1, "IT3011", "TOANCC_K45", "Khoa CNTT");
        StudentEnrollment e2 = createEnrollment(2L, s2, "IT3011", "CSDL_K44", "Khoa CNTT");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(e1, e2));

        flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(e1.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(e2.getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
    }

    @Test
    @DisplayName("[BUG_STU_01] Ưu tiên cohortYear chuẩn hóa trước chuỗi Dxx trong tên lớp và hỗ trợ định dạng D22/D23/D24")
    void detectFlags_WhenCohortYearNormalizedAndClassUsesDPrefix_ShouldClassifyAccurately() {
        Student explicitCohort = createStudent("4651050009", "D23CQCN01", "Khoa CNTT", 46);
        Student d22Student = createStudent("B22DCAT001", "D22CQCN01", "Khoa CNTT", null);
        Student d24Student = createStudent("B24DCAT002", "D24CQCN01", "Khoa CNTT", null);

        StudentEnrollment eRegular = createEnrollment(1L, explicitCohort, "IT3011", "K46_CTDLGT", "Khoa CNTT");
        StudentEnrollment eRetake = createEnrollment(2L, d22Student, "IT3011", "D23CQCN01_CTDL", "Khoa CNTT");
        StudentEnrollment eAdvanced = createEnrollment(3L, d24Student, "IT3011", "D23CQCN01_CTDL", "Khoa CNTT");

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(List.of(eRegular, eRetake, eAdvanced));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(eRegular.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(eRetake.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(eAdvanced.getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
        assertThat(response.getRegularCount()).isEqualTo(1);
        assertThat(response.getRetakeCount()).isEqualTo(1);
        assertThat(response.getAdvancedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-90][ESS-91] subjectFaculty null: đối soát chuyên ngành className và courseClassCode -> Gắn cờ COMPOSITE khi khác ngành")
    void detectFlags_WhenSubjectFacultyNullAndMajorDiffers_ShouldFlagComposite() {
        Student ktpmStudent = createStudent("4651050011", "K46-KTPM01", "Khoa Công nghệ Thông tin", 46);
        Student ktStudent = createStudent("4551020022", "K45-KT01", null, 45);
        Student cnttStudent = createStudent("4651050033", "K46-CNTT01", "Khoa Công nghệ Thông tin", 46);

        StudentEnrollment eKtpmCross = createEnrollment(10L, ktpmStudent, "IT3011", "K46_CNTT_01", null);
        StudentEnrollment eKtCross = createEnrollment(11L, ktStudent, "IT1001", "CNTT_K45_02", null);
        StudentEnrollment eCnttSame = createEnrollment(12L, cnttStudent, "IT3011", "K46_CNTT_01", null);

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID))
                .thenReturn(List.of(eKtpmCross, eKtCross, eCnttSame));

        FlagDetectionSummaryResponse response = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(eKtpmCross.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(eKtpmCross.getFlagReason()).contains("học ghép").contains("K46-KTPM01");
        assertThat(eKtCross.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(eCnttSame.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(response.getCompositeCount()).isEqualTo(2);
        assertThat(response.getRegularCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-91][ESS-93] Bộ dữ liệu QA sample_students_flags.xlsx phân loại chính xác 4 nhóm REGULAR/RETAKE/ADVANCED/COMPOSITE")
    void detectFlags_SampleStudentsFlagsExcel_ShouldMatchManualSummaryCounts() throws Exception {
        ClassPathResource resource = new ClassPathResource("test-data/sample_students_flags.xlsx");
        MockMultipartFile multipartFile;
        try (InputStream is = resource.getInputStream()) {
            multipartFile = new MockMultipartFile(
                    "file",
                    "sample_students_flags.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    is
            );
        }

        StudentImportHelper importHelper = new StudentImportHelper();
        List<StudentImportHelper.ParsedFullRow> parsedRows = importHelper.parseFullExcelRows(multipartFile);
        List<ErrorDetail> validationErrors = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (StudentImportHelper.ParsedFullRow parsed : parsedRows) {
            importHelper.validateFullRow(parsed.dto(), parsed.excelRowNumber(), SEMESTER_ID, seenKeys, false, validationErrors);
        }
        assertThat(validationErrors).isEmpty();

        List<StudentEnrollment> enrollments = new ArrayList<>();
        long idSeq = 1L;
        for (StudentImportHelper.ParsedFullRow parsed : parsedRows) {
            Student student = importHelper.buildStudentEntity(parsed.dto());
            enrollments.add(StudentEnrollment.builder()
                    .id(idSeq++)
                    .student(student)
                    .studentCode(student.getStudentCode())
                    .subjectCode(parsed.dto().getSubjectCode())
                    .subjectName(parsed.dto().getSubjectName())
                    .courseClassCode(parsed.dto().getCourseClassCode())
                    .semesterId(SEMESTER_ID)
                    .enrollmentType(EnrollmentType.REGULAR)
                    .isEligible(true)
                    .build());
        }

        when(studentEnrollmentRepository.findBySemesterId(SEMESTER_ID)).thenReturn(enrollments);

        FlagDetectionSummaryResponse summary = flagDetectionService.detectAndFlagEnrollments(SEMESTER_ID);

        assertThat(summary.getTotalProcessed()).isEqualTo(8);
        assertThat(summary.getRegularCount()).isEqualTo(2);
        assertThat(summary.getRetakeCount()).isEqualTo(2);
        assertThat(summary.getAdvancedCount()).isEqualTo(2);
        assertThat(summary.getCompositeCount()).isEqualTo(2);

        Map<String, StudentEnrollment> byCode = enrollments.stream()
                .collect(Collectors.toMap(StudentEnrollment::getStudentCode, Function.identity()));
        assertThat(byCode.get("4551050001").getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(byCode.get("4551050002").getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(byCode.get("4451050003").getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(byCode.get("4451050004").getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(byCode.get("4751050005").getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
        assertThat(byCode.get("4651050006").getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
        assertThat(byCode.get("4651050007").getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(byCode.get("4551020008").getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
    }

    @Test
    @DisplayName("[ESS-90] classifyStudentDTOs và StudentMapper trả đầy đủ enrollmentType và 3 cờ boolean trên StudentDTO")
    void classifyStudentDTOs_AndMapper_ShouldPopulateUnifiedFlagFields() {
        StudentDTO reg1 = StudentDTO.builder().mssv("4551050001").cohort("K45").faculty("CNTT").subjectCode("IT3010").build();
        StudentDTO reg2 = StudentDTO.builder().mssv("4551050002").cohort("K45").faculty("CNTT").subjectCode("IT3010").build();
        StudentDTO retakeDto = StudentDTO.builder().mssv("4451050003").cohort("K44").faculty("CNTT").subjectCode("IT3010").build();
        StudentDTO advDto = StudentDTO.builder().mssv("4651050006").cohort("K46").faculty("CNTT").subjectCode("IT3010").build();
        StudentDTO compDto = StudentDTO.builder().mssv("4551020008").cohort("K45").faculty("Kinh tế").subjectCode("IT3010").build();

        flagClassifier.classifyStudentDTOs(List.of(reg1, reg2, retakeDto, advDto, compDto), Collections.emptyMap());

        assertThat(retakeDto.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(retakeDto.isRetake()).isTrue();
        assertThat(advDto.getEnrollmentType()).isEqualTo(EnrollmentType.ADVANCED);
        assertThat(advDto.isAccelerated()).isTrue();
        assertThat(compDto.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(compDto.isCrossEnrolled()).isTrue();
        assertThat(reg1.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(reg1.isRetake()).isFalse();
        assertThat(reg1.isAccelerated()).isFalse();
        assertThat(reg1.isCrossEnrolled()).isFalse();

        Student enrollmentOwner = createStudent("4651050007", "K46-KTPM01", "Khoa CNTT", 46);
        StudentEnrollment enrollment = createEnrollment(99L, enrollmentOwner, "IT3050", "K46_CNTT_01", null);
        enrollment.setEnrollmentType(EnrollmentType.COMPOSITE);

        StudentDTO mapped = studentMapper.toStudentDTO(enrollment);
        assertThat(mapped.getEnrollmentType()).isEqualTo(EnrollmentType.COMPOSITE);
        assertThat(mapped.isCrossEnrolled()).isTrue();
        assertThat(mapped.isRetake()).isFalse();
        assertThat(mapped.isAccelerated()).isFalse();
    }

    @Test
    @DisplayName("[ESS-130] Sinh viên K46 học môn đại cương khi khóa chuẩn là K46 giữ nguyên isRetake=false, K45 là isRetake=true")
    void classifyStudentDTOs_GeneralSubject_ShouldNotFlagSameCohortAsRetake() {
        StudentDTO k46Reg1 = StudentDTO.builder().mssv("4651050001").cohort("K46").faculty("CNTT").subjectCode("1010038").build();
        StudentDTO k46Reg2 = StudentDTO.builder().mssv("4651050002").cohort("K46").faculty("CNTT").subjectCode("1010038").build();
        StudentDTO k45Retake = StudentDTO.builder().mssv("4551050012").cohort("K45").faculty("CNTT").subjectCode("1010038").build();

        Subject generalSubject = Subject.builder().subjectCode("1010038").isGeneral(true).build();
        Map<String, Subject> subjects = Map.of("1010038", generalSubject);

        flagClassifier.classifyStudentDTOs(List.of(k46Reg1, k46Reg2, k45Retake), subjects);

        assertThat(k46Reg1.isRetake()).isFalse();
        assertThat(k46Reg1.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(k46Reg2.isRetake()).isFalse();
        assertThat(k46Reg2.getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);

        assertThat(k45Retake.isRetake()).isTrue();
        assertThat(k45Retake.getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
    }
}
