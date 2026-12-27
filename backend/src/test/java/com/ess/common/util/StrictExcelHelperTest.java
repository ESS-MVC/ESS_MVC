package com.ess.common.util;

import com.ess.common.exception.BusinessException;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("[ESS-50] StrictExcelHelper Enterprise Unit Tests")
class StrictExcelHelperTest {

    private static final List<String> REQUIRED_HEADERS = List.of("Mã GV", "Họ và Tên", "Email");

    @Nested
    @DisplayName("validateExcelFile — Input & Extension Validation")
    class ValidateExcelFileTests {

        @Test
        @DisplayName("validateExcelFile_WhenFileIsNull_ShouldThrowBusinessException")
        void validateExcelFile_WhenFileIsNull_ShouldThrowBusinessException() {
            assertThatThrownBy(() -> StrictExcelHelper.validateExcelFile(null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("không được để trống");
        }

        @Test
        @DisplayName("validateExcelFile_WhenFileIsEmpty_ShouldThrowBusinessException")
        void validateExcelFile_WhenFileIsEmpty_ShouldThrowBusinessException() {
            MockMultipartFile emptyFile = new MockMultipartFile(
                    "file", "empty.xlsx", "application/octet-stream", new byte[0]);

            assertThatThrownBy(() -> StrictExcelHelper.validateExcelFile(emptyFile))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("không được để trống");
        }

        @ParameterizedTest
        @ValueSource(strings = {"data.csv", "data.txt", "data.pdf", "data.docx", "noextension"})
        @DisplayName("validateExcelFile_WhenInvalidExtension_ShouldThrowBusinessException")
        void validateExcelFile_WhenInvalidExtension_ShouldThrowBusinessException(String filename) {
            MockMultipartFile badFile = new MockMultipartFile(
                    "file", filename, "text/plain", "content".getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> StrictExcelHelper.validateExcelFile(badFile))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Định dạng file không hợp lệ");
        }

        @ParameterizedTest
        @ValueSource(strings = {"valid.xlsx", "valid.xls", "UPPER.XLSX", "Mixed.XlS"})
        @DisplayName("validateExcelFile_WhenValidExcelExtension_ShouldPass")
        void validateExcelFile_WhenValidExcelExtension_ShouldPass(String filename) {
            MockMultipartFile validFile = new MockMultipartFile(
                    "file", filename, "application/vnd.ms-excel", "bytes".getBytes(StandardCharsets.UTF_8));

            assertThatCode(() -> StrictExcelHelper.validateExcelFile(validFile))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("validateStrictHeaders — Decision Table & Normalization")
    class ValidateStrictHeadersTests {

        @Test
        @DisplayName("validateStrictHeaders_WhenHeaderRowIsNull_ShouldThrowBusinessException")
        void validateStrictHeaders_WhenHeaderRowIsNull_ShouldThrowBusinessException() {
            assertThatThrownBy(() -> StrictExcelHelper.validateStrictHeaders(null, REQUIRED_HEADERS))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("không có dòng tiêu đề");
        }

        @Test
        @DisplayName("validateStrictHeaders_WhenExactHeadersInDifferentOrderAndCase_ShouldMapCorrectIndices")
        void validateStrictHeaders_WhenExactHeadersInDifferentOrderAndCase_ShouldMapCorrectIndices() throws IOException {
            try (Workbook wb = new XSSFWorkbook()) {
                Row header = wb.createSheet("S").createRow(0);
                header.createCell(0).setCellValue("  email ");
                header.createCell(1).setCellValue("MÃ   GV");
                header.createCell(2).setCellValue("họ và tên");

                Map<String, Integer> map = StrictExcelHelper.validateStrictHeaders(header, REQUIRED_HEADERS);

                assertThat(map)
                        .containsEntry("Email", 0)
                        .containsEntry("Mã GV", 1)
                        .containsEntry("Họ và Tên", 2);
            }
        }

        @Test
        @DisplayName("validateStrictHeaders_WhenExtraColumnExists_ShouldThrowBusinessException")
        void validateStrictHeaders_WhenExtraColumnExists_ShouldThrowBusinessException() throws IOException {
            try (Workbook wb = new XSSFWorkbook()) {
                Row header = wb.createSheet("S").createRow(0);
                header.createCell(0).setCellValue("Mã GV");
                header.createCell(1).setCellValue("Họ và Tên");
                header.createCell(2).setCellValue("Email");
                header.createCell(3).setCellValue("Cột thừa");

                assertThatThrownBy(() -> StrictExcelHelper.validateStrictHeaders(header, REQUIRED_HEADERS))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("cột thừa")
                        .hasMessageContaining("Cột thừa");
            }
        }

        @Test
        @DisplayName("validateStrictHeaders_WhenDuplicateHeaderExists_ShouldThrowBusinessException")
        void validateStrictHeaders_WhenDuplicateHeaderExists_ShouldThrowBusinessException() throws IOException {
            try (Workbook wb = new XSSFWorkbook()) {
                Row header = wb.createSheet("S").createRow(0);
                header.createCell(0).setCellValue("Mã GV");
                header.createCell(1).setCellValue("mã gv");
                header.createCell(2).setCellValue("Họ và Tên");
                header.createCell(3).setCellValue("Email");

                assertThatThrownBy(() -> StrictExcelHelper.validateStrictHeaders(header, REQUIRED_HEADERS))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("trùng tiêu đề");
            }
        }

        @Test
        @DisplayName("validateStrictHeaders_WhenMissingRequiredColumn_ShouldThrowBusinessException")
        void validateStrictHeaders_WhenMissingRequiredColumn_ShouldThrowBusinessException() throws IOException {
            try (Workbook wb = new XSSFWorkbook()) {
                Row header = wb.createSheet("S").createRow(0);
                header.createCell(0).setCellValue("Mã GV");
                header.createCell(1).setCellValue("Email");

                assertThatThrownBy(() -> StrictExcelHelper.validateStrictHeaders(header, REQUIRED_HEADERS))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("thiếu cột bắt buộc")
                        .hasMessageContaining("Họ và Tên");
            }
        }
    }

    @Nested
    @DisplayName("Data Row & Template Utilities")
    class RowAndTemplateTests {

        @Test
        @DisplayName("assertNoExtraDataCells_WhenDataExistsOutsideHeaderColumns_ShouldThrowBusinessException")
        void assertNoExtraDataCells_WhenDataExistsOutsideHeaderColumns_ShouldThrowBusinessException() throws IOException {
            try (Workbook wb = new XSSFWorkbook()) {
                Row row = wb.createSheet("S").createRow(1);
                row.createCell(0).setCellValue("GV001");
                row.createCell(1).setCellValue("Nguyễn A");
                row.createCell(2).setCellValue("a@qnu.edu.vn");
                row.createCell(3).setCellValue("dữ liệu ngoài cột");

                Map<String, Integer> validCols = Map.of("Mã GV", 0, "Họ và Tên", 1, "Email", 2);

                assertThatThrownBy(() -> StrictExcelHelper.assertNoExtraDataCells(row, validCols, 2))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("Dòng 2")
                        .hasMessageContaining("cột thừa");
            }
        }

        @Test
        @DisplayName("isRowBlank_WhenRowIsNullOrWhitespaceOnly_ShouldReturnTrue")
        void isRowBlank_WhenRowIsNullOrWhitespaceOnly_ShouldReturnTrue() throws IOException {
            Map<String, Integer> cols = Map.of("Mã GV", 0, "Email", 1);
            assertThat(StrictExcelHelper.isRowBlank(null, cols)).isTrue();

            try (Workbook wb = new XSSFWorkbook()) {
                Row blankRow = wb.createSheet("S").createRow(1);
                blankRow.createCell(0).setCellValue("   ");
                blankRow.createCell(1).setCellValue("");
                assertThat(StrictExcelHelper.isRowBlank(blankRow, cols)).isTrue();

                blankRow.createCell(1).setCellValue("a@qnu.edu.vn");
                assertThat(StrictExcelHelper.isRowBlank(blankRow, cols)).isFalse();
            }
        }

        @Test
        @DisplayName("buildTemplateBytes_ShouldProduceReadableWorkbookWithExactHeadersAndSampleRow")
        void buildTemplateBytes_ShouldProduceReadableWorkbookWithExactHeadersAndSampleRow() throws IOException {
            byte[] bytes = StrictExcelHelper.buildTemplateBytes(
                    "Mau",
                    REQUIRED_HEADERS,
                    List.of("GV001", "TS. Nguyễn A", "nva@qnu.edu.vn")
            );

            assertThat(bytes).isNotEmpty();
            try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                Sheet sheet = wb.getSheet("Mau");
                assertThat(sheet).isNotNull();
                assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Mã GV");
                assertThat(sheet.getRow(1).getCell(2).getStringCellValue()).isEqualTo("nva@qnu.edu.vn");
            }
        }
    }
}
