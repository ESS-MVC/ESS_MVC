package com.ess.modules.student.service.helper;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.StudentExcelRowDto;
import com.ess.modules.student.service.helper.StudentImportHelper.NameParts;
import com.ess.modules.student.service.helper.StudentImportHelper.ParsedFullRow;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StudentImportHelperTest {

    private final StudentImportHelper importHelper = new StudentImportHelper();

    @Test
    @DisplayName("[ESS-86] Tách họ tên tiếng Việt: 1 từ, 2 từ, 4+ từ và nhiều khoảng trắng thừa")
    void splitVietnameseName_ShouldSplitAccuratelyAcrossAllFormats() {
        NameParts singleWord = importHelper.splitVietnameseName("Hùng");
        assertThat(singleWord.fullName()).isEqualTo("Hùng");
        assertThat(singleWord.middleName()).isEmpty();
        assertThat(singleWord.firstName()).isEqualTo("Hùng");

        NameParts twoWords = importHelper.splitVietnameseName("Lê Nam");
        assertThat(twoWords.fullName()).isEqualTo("Lê Nam");
        assertThat(twoWords.middleName()).isEqualTo("Lê");
        assertThat(twoWords.firstName()).isEqualTo("Nam");

        NameParts multiWords = importHelper.splitVietnameseName("Nguyễn Thị Thu Hương");
        assertThat(multiWords.fullName()).isEqualTo("Nguyễn Thị Thu Hương");
        assertThat(multiWords.middleName()).isEqualTo("Nguyễn Thị Thu");
        assertThat(multiWords.firstName()).isEqualTo("Hương");

        NameParts extraSpaces = importHelper.splitVietnameseName("   Võ   Thành   Đạt   ");
        assertThat(extraSpaces.fullName()).isEqualTo("Võ Thành Đạt");
        assertThat(extraSpaces.middleName()).isEqualTo("Võ Thành");
        assertThat(extraSpaces.firstName()).isEqualTo("Đạt");
    }

    @Test
    @DisplayName("[ESS-86] Đọc file Excel tách sẵn 2 cột Họ đệm và Tên -> Tự động nhận diện header và ghép fullName")
    void parseFullExcelRows_WhenFileHasSplitNameColumns_ShouldParseMiddleAndFirstName() throws IOException {
        byte[] bytes;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Students");
            Row header = sheet.createRow(0);
            String[] headers = {
                    "STT", "Mã sinh viên", "Họ đệm", "Tên", "Ngày sinh",
                    "Giới tính", "Lớp", "Khoa", "Mã môn học", "Tên môn học", "Mã lớp học phần"
            };
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }

            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(1);
            row.createCell(1).setCellValue("4651050001");
            row.createCell(2).setCellValue("Võ Thành");
            row.createCell(3).setCellValue("Đạt");
            row.createCell(4).setCellValue("15/05/2005");
            row.createCell(5).setCellValue("Nam");
            row.createCell(6).setCellValue("K46A-CNTT");
            row.createCell(7).setCellValue("Khoa Công nghệ Thông tin");
            row.createCell(8).setCellValue("IT3011");
            row.createCell(9).setCellValue("Cấu trúc dữ liệu");
            row.createCell(10).setCellValue("K46_IT3011_01");

            workbook.write(out);
            bytes = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "split_names.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                bytes
        );

        List<ParsedFullRow> parsed = importHelper.parseFullExcelRows(file);

        assertThat(parsed).hasSize(1);
        StudentExcelRowDto dto = parsed.getFirst().dto();
        assertThat(dto.getStudentCode()).isEqualTo("4651050001");
        assertThat(dto.getMiddleName()).isEqualTo("Võ Thành");
        assertThat(dto.getFirstName()).isEqualTo("Đạt");
        assertThat(dto.getFullName()).isEqualTo("Võ Thành Đạt");
        assertThat(dto.getDateOfBirthStr()).isEqualTo("15/05/2005");
        assertThat(dto.getCourseClassCode()).isEqualTo("K46_IT3011_01");
    }

    @Test
    @DisplayName("[ESS-86] File .xlsx hỏng cấu trúc OOXML/ZIP -> Ném BusinessException (HTTP 400), không lọt RuntimeException/500")
    void parseFullExcelRows_WhenFileBytesCorrupted_ShouldThrowBusinessException() {
        MockMultipartFile corrupted = new MockMultipartFile(
                "file",
                "corrupted.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "NOT_A_VALID_ZIP_OR_OOXML_CONTENT_CORRUPTED".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> importHelper.parseFullExcelRows(corrupted))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("[ESS-86] Kiểm tra biên độ dài MSSV (7, 8, 12, 13 ký tự, ký tự đặc biệt) và tiền tố khóa hợp lệ")
    void validateFullRow_ShouldEnforceStudentCodeLengthBoundariesAndCohortPrefix() {
        assertStudentCodeValid("46510501", true);
        assertStudentCodeValid("465105000123", true);
        assertStudentCodeValid("20210001", true);

        assertStudentCodeValid("4651050", false);
        assertStudentCodeValid("4651050001234", false);
        assertStudentCodeValid("4651-05001", false);
        assertStudentCodeValid("00123456", false);
        assertStudentCodeValid("99123456", false);
        assertStudentCodeValid("20990001", false);
    }

    private void assertStudentCodeValid(String code, boolean expectedValid) {
        StudentExcelRowDto dto = StudentExcelRowDto.builder()
                .stt(1)
                .studentCode(code)
                .fullName("Nguyễn Văn A")
                .dateOfBirthStr("15/05/2003")
                .gender("Nam")
                .className("K46A-CNTT")
                .faculty("CNTT")
                .subjectCode("IT3011")
                .subjectName("CTDL")
                .courseClassCode("K46_IT3011_01")
                .build();

        List<ErrorDetail> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        importHelper.validateFullRow(dto, 2, "2025.1", seen, false, errors);

        if (expectedValid) {
            assertThat(errors).as("Expected valid MSSV: %s", code).isEmpty();
        } else {
            assertThat(errors)
                    .as("Expected invalid MSSV: %s", code)
                    .anyMatch(e -> "studentCode".equals(e.getField()));
        }
    }

    @Test
    @DisplayName("[ESS-89] Bộ dữ liệu thử nghiệm QA (valid 100, invalid, duplicate, 550) khớp hoàn toàn với bộ validate")
    void qaFixtures_ShouldMatchExpectedRowCountsAndValidationResults() throws IOException {
        List<ParsedFullRow> validRows = parseClasspathFixture("test-data/sample_students_valid.xlsx");
        assertThat(validRows).hasSize(100);
        assertThat(validateAll(validRows)).isEmpty();

        List<ParsedFullRow> invalidRows = parseClasspathFixture("test-data/sample_students_invalid.xlsx");
        assertThat(invalidRows).hasSize(10);
        List<ErrorDetail> invalidErrors = validateAll(invalidRows);
        assertThat(invalidErrors)
                .extracting(ErrorDetail::getField)
                .contains("studentCode", "dateOfBirth", "fullName", "subjectCode", "courseClassCode", "className");

        List<ParsedFullRow> duplicateRows = parseClasspathFixture("test-data/sample_students_duplicate.xlsx");
        assertThat(duplicateRows).hasSize(4);
        List<ErrorDetail> dupErrors = validateAll(duplicateRows);
        assertThat(dupErrors).hasSize(1);
        assertThat(dupErrors.getFirst().getReason()).contains("trùng lặp");

        List<ParsedFullRow> bulk500Rows = parseClasspathFixture("test-data/sample_students_500.xlsx");
        assertThat(bulk500Rows).hasSize(550);
        assertThat(validateAll(bulk500Rows)).isEmpty();
    }

    private List<ParsedFullRow> parseClasspathFixture(String classpathLocation) throws IOException {
        ClassPathResource resource = new ClassPathResource(classpathLocation);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                resource.getFilename(),
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                resource.getInputStream()
        );
        return importHelper.parseFullExcelRows(file);
    }

    private List<ErrorDetail> validateAll(List<ParsedFullRow> parsedRows) {
        List<ErrorDetail> errors = new ArrayList<>();
        Set<String> fileKeys = new HashSet<>();
        for (ParsedFullRow parsed : parsedRows) {
            importHelper.validateFullRow(parsed.dto(), parsed.excelRowNumber(), "2025.1", fileKeys, false, errors);
        }
        return errors;
    }

    @Test
    @DisplayName("[ESS-132] Đọc file Excel 11 cột chuẩn: parseAndValidateSimpleRows phải ghép đủ fullName và lấy đúng subjectCode")
    void parseAndValidateSimpleRows_When11ColumnsTemplate_ShouldConcatFullNameAndExtractCorrectSubjectCode() throws IOException {
        byte[] bytes;
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Students");
            Row header = sheet.createRow(0);
            String[] headers = {
                    "STT", "Mã sinh viên", "Họ đệm", "Tên", "Ngày sinh",
                    "Giới tính", "Lớp", "Khoa", "Mã môn học", "Tên môn học", "Mã lớp học phần"
            };
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }

            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(1);
            row.createCell(1).setCellValue("4651050002");
            row.createCell(2).setCellValue("Nguyễn Huỳnh");
            row.createCell(3).setCellValue("Như");
            row.createCell(4).setCellValue("20/07/2004");
            row.createCell(5).setCellValue("Nữ");
            row.createCell(6).setCellValue("K46-CNTT01");
            row.createCell(7).setCellValue("Công nghệ thông tin");
            row.createCell(8).setCellValue("1050273");
            row.createCell(9).setCellValue("Triết học Mác - Lênin");
            row.createCell(10).setCellValue("K46_1050273_01");

            workbook.write(out);
            bytes = out.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "template_11_cols.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                bytes
        );

        List<StudentImportHelper.SimpleImportRow> rows = importHelper.parseAndValidateSimpleRows(file);

        assertThat(rows).hasSize(1);
        StudentImportHelper.SimpleImportRow firstRow = rows.getFirst();
        assertThat(firstRow.studentCode()).isEqualTo("4651050002");
        assertThat(firstRow.fullName()).isEqualTo("Nguyễn Huỳnh Như");
        assertThat(firstRow.subjectCode()).isEqualTo("1050273");
        assertThat(firstRow.subjectCode()).doesNotContain("thông tin");
    }

    @Test
    @DisplayName("[ESS-134] Nhận diện cohort_year cho lớp định dạng Dxx và MSSV bắt đầu bằng chữ cái")
    void extractCohortYear_ShouldHandleDxxClassesAndAlphabeticStudentCodes() {
        Integer d22Cohort = importHelper.extractCohortYear("B22DCAT001", "D22CQCN01");
        assertThat(d22Cohort).isEqualTo(2022);

        Integer d23Cohort = importHelper.extractCohortYear("B23DCAT002", "D23CQCN02");
        assertThat(d23Cohort).isEqualTo(2023);

        Integer k46Cohort = importHelper.extractCohortYear("4651050001", "K46 CNTT A");
        assertThat(k46Cohort).isEqualTo(46);
    }
}

