package com.ess.common.util;

import com.ess.common.exception.BusinessException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class StrictExcelHelper {

    private static final ThreadLocal<DataFormatter> DATA_FORMATTER = ThreadLocal.withInitial(DataFormatter::new);

    private StrictExcelHelper() {
    }

    public static void validateExcelFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("File Excel không được để trống");
        }
        String name = file.getOriginalFilename();
        if (name == null || (!name.toLowerCase(Locale.ROOT).endsWith(".xlsx")
                && !name.toLowerCase(Locale.ROOT).endsWith(".xls"))) {
            throw new BusinessException("Định dạng file không hợp lệ. Chỉ chấp nhận tệp Excel (.xlsx, .xls)");
        }
    }

    /**
     * Validates that the Excel header row matches the exact set of required headers:
     * no missing required columns, no duplicate headers, and no extra columns.
     */
    public static Map<String, Integer> validateStrictHeaders(Row headerRow, List<String> requiredHeaders) {
        return validateStrictHeaders(headerRow, requiredHeaders, List.of());
    }

    /** As above, with an explicit allowlist of optional columns. */
    public static Map<String, Integer> validateStrictHeaders(
            Row headerRow, List<String> requiredHeaders, List<String> optionalHeaders) {
        if (headerRow == null) {
            throw new BusinessException("File Excel không có dòng tiêu đề. Yêu cầu đủ các cột: "
                    + String.join(", ", requiredHeaders));
        }

        Map<String, String> normalizedToCanonical = new LinkedHashMap<>();
        for (String req : requiredHeaders) {
            normalizedToCanonical.put(normalizeHeader(req), req);
        }

        for (String optional : optionalHeaders) {
            normalizedToCanonical.put(normalizeHeader(optional), optional);
        }

        Map<String, Integer> headerIndexMap = new LinkedHashMap<>();
        List<String> extraHeaders = new ArrayList<>();
        List<String> duplicateHeaders = new ArrayList<>();

        short lastCellNum = headerRow.getLastCellNum();
        for (int col = 0; col < lastCellNum; col++) {
            String raw = getCellString(headerRow, col);
            if (raw.isEmpty()) {
                continue;
            }
            String normalized = normalizeHeader(raw);
            String canonical = normalizedToCanonical.get(normalized);
            if (canonical == null) {
                extraHeaders.add(raw);
            } else if (headerIndexMap.containsKey(canonical)) {
                duplicateHeaders.add(raw);
            } else {
                headerIndexMap.put(canonical, col);
            }
        }

        if (!extraHeaders.isEmpty()) {
            throw new BusinessException("File Excel chứa cột thừa không được phép: "
                    + String.join(", ", extraHeaders)
                    + ". Chỉ chấp nhận đúng các cột bắt buộc: "
                    + String.join(", ", requiredHeaders)
                    + (optionalHeaders.isEmpty() ? "" : ". Cột tùy chọn: " + String.join(", ", optionalHeaders)));
        }

        if (!duplicateHeaders.isEmpty()) {
            throw new BusinessException("File Excel có cột bị trùng tiêu đề: "
                    + String.join(", ", duplicateHeaders));
        }

        List<String> missingHeaders = new ArrayList<>();
        for (String req : requiredHeaders) {
            if (!headerIndexMap.containsKey(req)) {
                missingHeaders.add(req);
            }
        }

        if (!missingHeaders.isEmpty()) {
            throw new BusinessException("File Excel thiếu cột bắt buộc: "
                    + String.join(", ", missingHeaders)
                    + ". Yêu cầu đúng các cột: "
                    + String.join(", ", requiredHeaders));
        }

        return headerIndexMap;
    }

    public static void assertNoExtraDataCells(Row row, Map<String, Integer> validColumnIndices, int excelRowNum) {
        if (row == null) {
            return;
        }
        short lastCellNum = row.getLastCellNum();
        for (int col = 0; col < lastCellNum; col++) {
            if (!validColumnIndices.containsValue(col) && !getCellString(row, col).isEmpty()) {
                throw new BusinessException("Dòng " + excelRowNum
                        + " chứa dữ liệu ở cột thừa không nằm trong cấu trúc bảng cho phép");
            }
        }
    }

    public static String getCellString(Row row, int colIdx) {
        if (row == null || colIdx < 0) {
            return "";
        }
        Cell cell = row.getCell(colIdx, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) {
            return "";
        }
        return DATA_FORMATTER.get().formatCellValue(cell).trim();
    }

    public static boolean isRowBlank(Row row, Map<String, Integer> headerIndexMap) {
        if (row == null) {
            return true;
        }
        for (int col : headerIndexMap.values()) {
            if (!getCellString(row, col).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public static byte[] buildTemplateBytes(String sheetName, List<String> headers, List<String> sampleRow) {
        return buildWorkbookBytes(sheetName, headers,
                sampleRow == null || sampleRow.isEmpty() ? List.of() : List.of(sampleRow));
    }

    /** Builds a plain text-cell workbook: catalog strings are never Excel formulas. */
    public static byte[] buildWorkbookBytes(String sheetName, List<String> headers, List<List<String>> rows) {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(sheetName);
            CellStyle headerStyle = workbook.createCellStyle();
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headerStyle);
            }

            int rowNumber = 1;
            for (List<String> values : rows) {
                Row row = sheet.createRow(rowNumber++);
                for (int i = 0; i < values.size(); i++) {
                    row.createCell(i).setCellValue(values.get(i));
                }
            }

            for (int i = 0; i < headers.size(); i++) {
                sheet.autoSizeColumn(i);
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("Không thể tạo file Excel");
        }
    }

    private static String normalizeHeader(String raw) {
        return raw.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
