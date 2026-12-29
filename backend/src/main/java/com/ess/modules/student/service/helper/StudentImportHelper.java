package com.ess.modules.student.service.helper;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.StudentExcelRowDto;
import com.ess.modules.student.entity.Student;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.Period;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
public class StudentImportHelper {

    public static final Pattern STUDENT_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9]{8,12}$");
    public static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern K_COHORT_PATTERN = Pattern.compile("(?i)K(\\d{2,3})");
    private static final Pattern D_COHORT_PATTERN = Pattern.compile("(?i)(?:^|[^A-Z0-9])D(\\d{2})");
    private static final Pattern ALPHA_STUDENT_CODE_PATTERN = Pattern.compile("^[A-Za-z](\\d{2})");

    public record NameParts(String fullName, String middleName, String firstName) {
    }

    public record ParsedFullRow(int excelRowNumber, StudentExcelRowDto dto) {
    }

    public record SimpleImportRow(int rowNumber, String studentCode, String fullName, String subjectCode) {
    }

    /** Parsed column positions are shared with the exact existing parser, including split names. */
    public record WorkbookRows<T>(List<T> rows, Map<String,Integer> columns) {
        public WorkbookRows {
            rows = List.copyOf(rows);
            columns = Map.copyOf(columns);
        }
    }

    private record FullColumnLayout(
            int sttCol,
            int studentCodeCol,
            int fullNameCol,
            int middleNameCol,
            int firstNameCol,
            int dobCol,
            int genderCol,
            int classNameCol,
            int facultyCol,
            int subjectCodeCol,
            int subjectNameCol,
            int courseClassCodeCol,
            boolean splitNameColumns
    ) {
        static FullColumnLayout defaultMergedLayout() {
            return new FullColumnLayout(0, 1, 2, -1, -1, 3, 4, 5, 6, 7, 8, 9, false);
        }
    }

    public static NameParts splitName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return new NameParts("", "", "");
        }
        String normalized = fullName.trim().replaceAll("\\s+", " ");
        String[] parts = normalized.split(" ");
        if (parts.length == 1) {
            return new NameParts(normalized, "", parts[0]);
        }
        String firstName = parts[parts.length - 1];
        String middleName = String.join(" ", Arrays.copyOf(parts, parts.length - 1));
        return new NameParts(normalized, middleName, firstName);
    }

    public NameParts splitVietnameseName(String fullName) {
        return splitName(fullName);
    }

    public void validateFile(MultipartFile file, boolean allowCsv) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("File Excel không được để trống");
        }
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null) {
            throw new BusinessException(allowCsv
                    ? "Định dạng file không hợp lệ. Vui lòng tải lên file (.xlsx, .xls, .csv)"
                    : "Định dạng file không hợp lệ. Vui lòng tải lên file Excel (.xlsx, .xls)");
        }
        String lowerName = originalFilename.toLowerCase(Locale.ROOT);
        boolean validExcel = lowerName.endsWith(".xlsx") || lowerName.endsWith(".xls");
        boolean validCsv = allowCsv && lowerName.endsWith(".csv");
        if (!validExcel && !validCsv) {
            throw new BusinessException(allowCsv
                    ? "Định dạng file không hợp lệ. Vui lòng tải lên file (.xlsx, .xls, .csv)"
                    : "Định dạng file không hợp lệ. Vui lòng tải lên file Excel (.xlsx, .xls)");
        }
    }

    public List<ParsedFullRow> parseFullExcelRows(MultipartFile file) {
        return parseFullWorkbook(file).rows();
    }

    public WorkbookRows<ParsedFullRow> parseFullWorkbook(MultipartFile file) {
        validateFile(file, false);
        List<ParsedFullRow> parsedRows = new ArrayList<>();
        Map<String,Integer> columns;

        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
            if (sheet == null || sheet.getLastRowNum() < 1) {
                throw new BusinessException("File Excel không được để trống");
            }

            FullColumnLayout layout = detectColumnLayout(sheet.getRow(0));
            columns = columnsFor(layout);
            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (isRowEmpty(row)) {
                    continue;
                }
                parsedRows.add(new ParsedFullRow(rowIndex + 1, mapRowToDto(row, layout)));
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            // Convert corrupted OOXML/ZIP or POI runtime errors into HTTP 400 BusinessException instead of HTTP 500
            log.error("Lỗi khi đọc file Excel: {}", ex.getMessage(), ex);
            throw new BusinessException("File Excel bị hỏng hoặc không đúng định dạng hợp lệ: " + ex.getMessage());
        }

        if (parsedRows.isEmpty()) {
            throw new BusinessException("File Excel không được để trống");
        }
        return new WorkbookRows<>(parsedRows, columns);
    }

    public List<SimpleImportRow> parseAndValidateSimpleRows(MultipartFile file) {
        var plan = parseSimpleWorkbook(file);
        var errors = validateSimpleRows(plan.rows());
        if (!errors.isEmpty()) {
            ErrorDetail first = errors.getFirst();
            throw new BusinessException("Dòng " + first.getRow() + ": " + first.getReason());
        }
        return plan.rows();
    }

    public WorkbookRows<SimpleImportRow> parseSimpleWorkbook(MultipartFile file) {
        validateFile(file, true);
        String filename = file.getOriginalFilename();
        var workbook = (filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".csv"))
                ? new WorkbookRows<>(parseCsvSimpleRows(file), Map.of("studentCode",0,"fullName",1,"subjectCode",2))
                : parseExcelSimpleRows(file);
        if (workbook.rows().isEmpty()) {
            throw new BusinessException("Tệp danh sách sinh viên không có dữ liệu hợp lệ");
        }
        return workbook;
    }

    public List<ErrorDetail> validateSimpleRows(List<SimpleImportRow> rows) {
        List<ErrorDetail> errors = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (SimpleImportRow row : rows) {
            String studentCodeError = findStudentCodeValidationError(row.studentCode());
            if (studentCodeError != null) {
                addError(errors, row.rowNumber(), "studentCode", row.studentCode(),
                        studentCodeError + " (" + row.studentCode() + ")");
            }
            if (row.fullName() == null || row.fullName().isBlank()) {
                addError(errors, row.rowNumber(), "fullName", row.fullName(), "Họ và tên không được để trống");
            }
            if (studentCodeError == null) {
                String subjectKey = row.subjectCode() != null ? row.subjectCode().toUpperCase(Locale.ROOT) : "";
                String uniqueKey = row.studentCode().toUpperCase(Locale.ROOT) + "_" + subjectKey;
                if (!seenKeys.add(uniqueKey)) {
                    addError(errors, row.rowNumber(), "studentCode", row.studentCode(),
                            "Trùng lặp MSSV " + row.studentCode() + " trong file import");
                }
            }
        }
        return errors;
    }

    public void validateFullRow(
            StudentExcelRowDto rowDto,
            int rowNumber,
            String semesterId,
            Set<String> fileEnrollmentKeys,
            boolean existsInDb,
            List<ErrorDetail> errors
    ) {
        String studentCode = rowDto.getStudentCode();
        String studentCodeError = findStudentCodeValidationError(studentCode);
        if (studentCodeError != null) {
            addError(errors, rowNumber, "studentCode", studentCode, studentCodeError);
        }

        if (rowDto.getFullName() == null || rowDto.getFullName().isBlank()) {
            addError(errors, rowNumber, "fullName", rowDto.getFullName(), "Họ và tên không được để trống");
        }
        if (rowDto.getClassName() == null || rowDto.getClassName().isBlank()) {
            addError(errors, rowNumber, "className", rowDto.getClassName(), "Lớp không được để trống");
        }

        String subjectCode = rowDto.getSubjectCode();
        if (subjectCode == null || subjectCode.isBlank()) {
            addError(errors, rowNumber, "subjectCode", subjectCode, "Mã môn học không được để trống");
        }
        if (rowDto.getCourseClassCode() == null || rowDto.getCourseClassCode().isBlank()) {
            addError(errors, rowNumber, "courseClassCode", rowDto.getCourseClassCode(), "Mã lớp học phần không được để trống");
        }

        validateDateOfBirth(rowDto.getDateOfBirthStr(), rowNumber, errors);

        if (studentCode != null && !studentCode.isBlank() && subjectCode != null && !subjectCode.isBlank()) {
            String duplicateKey = studentCode.trim().toUpperCase(Locale.ROOT) + "_" + subjectCode.trim().toUpperCase(Locale.ROOT);
            if (!fileEnrollmentKeys.add(duplicateKey)) {
                addError(errors, rowNumber, "studentCode", studentCode,
                        "Sinh viên đã đăng ký môn học này trong file Excel (trùng lặp dòng)");
            } else if (existsInDb) {
                addError(errors, rowNumber, "studentCode", studentCode,
                        "Sinh viên đã đăng ký môn học này trong học kỳ " + semesterId + " (đã tồn tại trong CSDL)");
            }
        }
    }

    public String findStudentCodeValidationError(String studentCode) {
        if (studentCode == null || studentCode.isBlank()) {
            return "Mã sinh viên không được để trống";
        }
        String trimmed = studentCode.trim();
        if (!STUDENT_CODE_PATTERN.matcher(trimmed).matches()) {
            return "Mã sinh viên không hợp lệ (MSSV phải từ 8-12 ký tự chữ và số)";
        }
        if (Character.isDigit(trimmed.charAt(0)) && !hasValidNumericCohortPrefix(trimmed)) {
            return "Mã sinh viên không hợp lệ (tiền tố khóa học/năm tuyển sinh không đúng quy chuẩn ESS)";
        }
        return null;
    }

    private boolean hasValidNumericCohortPrefix(String code) {
        if (code.length() < 4 || !Character.isDigit(code.charAt(1))) {
            return false;
        }
        String twoDigitPrefix = code.substring(0, 2);
        if ("19".equals(twoDigitPrefix) || "20".equals(twoDigitPrefix)) {
            for (int i = 0; i < 4; i++) {
                if (!Character.isDigit(code.charAt(i))) {
                    return false;
                }
            }
            int admissionYear = Integer.parseInt(code.substring(0, 4));
            return admissionYear >= 1995 && admissionYear <= Year.now().getValue() + 1;
        }
        int qnuCohort = Integer.parseInt(twoDigitPrefix);
        return qnuCohort >= 30 && qnuCohort <= 65;
    }

    public Student buildStudentEntity(StudentExcelRowDto dto) {
        LocalDate dob = null;
        if (dto.getDateOfBirthStr() != null && !dto.getDateOfBirthStr().isBlank()) {
            dob = LocalDate.parse(dto.getDateOfBirthStr().trim(), DATE_FORMATTER);
        }

        NameParts nameParts = resolveNameParts(dto);

        return Student.builder()
                .studentCode(dto.getStudentCode().trim())
                .fullName(nameParts.fullName())
                .middleName(nameParts.middleName())
                .firstName(nameParts.firstName())
                .dateOfBirth(dob)
                .gender(dto.getGender() != null ? dto.getGender().trim() : null)
                .className(dto.getClassName() != null ? dto.getClassName().trim() : null)
                .faculty(dto.getFaculty() != null ? dto.getFaculty().trim() : null)
                .cohortYear(extractCohortYear(dto.getStudentCode(), dto.getClassName()))
                .build();
    }

    private NameParts resolveNameParts(StudentExcelRowDto dto) {
        boolean hasSplitParts = dto.getFirstName() != null && !dto.getFirstName().isBlank();
        if (hasSplitParts) {
            String middle = dto.getMiddleName() != null ? dto.getMiddleName().trim().replaceAll("\\s+", " ") : "";
            String first = dto.getFirstName().trim().replaceAll("\\s+", " ");
            String full = (dto.getFullName() != null && !dto.getFullName().isBlank())
                    ? dto.getFullName().trim().replaceAll("\\s+", " ")
                    : (middle.isEmpty() ? first : middle + " " + first);
            return new NameParts(full, middle, first);
        }
        return splitName(dto.getFullName());
    }

    public Integer extractCohortYear(String studentCode, String className) {
        if (className != null) {
            Matcher kMatcher = K_COHORT_PATTERN.matcher(className);
            if (kMatcher.find()) {
                return Integer.parseInt(kMatcher.group(1));
            }
            Matcher dMatcher = D_COHORT_PATTERN.matcher(className);
            if (dMatcher.find()) {
                return 2000 + Integer.parseInt(dMatcher.group(1));
            }
        }
        if (studentCode != null) {
            String trimmed = studentCode.trim();
            Matcher alphaMatcher = ALPHA_STUDENT_CODE_PATTERN.matcher(trimmed);
            if (alphaMatcher.find()) {
                return 2000 + Integer.parseInt(alphaMatcher.group(1));
            }
            if (trimmed.length() >= 4) {
                try {
                    int year4 = Integer.parseInt(trimmed.substring(0, 4));
                    if (year4 >= 1990 && year4 <= 2050) {
                        return year4;
                    }
                    int prefix2 = Integer.parseInt(trimmed.substring(0, 2));
                    if (prefix2 >= 30 && prefix2 <= 99) {
                        return prefix2;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    private FullColumnLayout detectColumnLayout(Row headerRow) {
        if (headerRow == null) {
            return FullColumnLayout.defaultMergedLayout();
        }
        int sttCol = -1;
        int studentCodeCol = -1;
        int fullNameCol = -1;
        int middleNameCol = -1;
        int firstNameCol = -1;
        int dobCol = -1;
        int genderCol = -1;
        int classNameCol = -1;
        int facultyCol = -1;
        int subjectCodeCol = -1;
        int subjectNameCol = -1;
        int courseClassCodeCol = -1;

        for (int c = 0; c < headerRow.getLastCellNum(); c++) {
            String header = getCellValue(headerRow.getCell(c)).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
            if (header.isEmpty()) {
                continue;
            }
            if (header.equals("stt")) {
                sttCol = c;
            } else if (header.contains("mã sinh viên") || header.contains("ma sinh vien") || header.equals("mssv")) {
                studentCodeCol = c;
            } else if (header.equals("họ đệm") || header.contains("họ và tên đệm") || header.equals("họ lót") || header.equals("middle name")) {
                middleNameCol = c;
            } else if (header.equals("tên") || header.equals("tên riêng") || header.equals("first name")) {
                firstNameCol = c;
            } else if (header.contains("họ và tên") || header.contains("họ tên") || header.equals("full name")) {
                fullNameCol = c;
            } else if (header.contains("ngày sinh") || header.equals("dob")) {
                dobCol = c;
            } else if (header.contains("giới tính")) {
                genderCol = c;
            } else if (header.equals("lớp") || header.contains("lớp sinh hoạt")) {
                classNameCol = c;
            } else if (header.contains("khoa") || header.equals("faculty")) {
                facultyCol = c;
            } else if (header.contains("mã môn") || header.contains("mã học phần")) {
                subjectCodeCol = c;
            } else if (header.contains("tên môn")) {
                subjectNameCol = c;
            } else if (header.contains("lớp học phần") || header.contains("mã lớp học phần")) {
                courseClassCodeCol = c;
            }
        }

        if (middleNameCol >= 0 && firstNameCol >= 0) {
            return new FullColumnLayout(
                    sttCol >= 0 ? sttCol : 0,
                    studentCodeCol >= 0 ? studentCodeCol : 1,
                    fullNameCol,
                    middleNameCol,
                    firstNameCol,
                    dobCol >= 0 ? dobCol : 4,
                    genderCol >= 0 ? genderCol : 5,
                    classNameCol >= 0 ? classNameCol : 6,
                    facultyCol >= 0 ? facultyCol : 7,
                    subjectCodeCol >= 0 ? subjectCodeCol : 8,
                    subjectNameCol >= 0 ? subjectNameCol : 9,
                    courseClassCodeCol >= 0 ? courseClassCodeCol : 10,
                    true
            );
        }

        if (fullNameCol >= 0 || studentCodeCol >= 0 || subjectCodeCol >= 0) {
            return new FullColumnLayout(
                    sttCol >= 0 ? sttCol : 0,
                    studentCodeCol >= 0 ? studentCodeCol : 1,
                    fullNameCol >= 0 ? fullNameCol : 2,
                    -1,
                    -1,
                    dobCol >= 0 ? dobCol : 3,
                    genderCol >= 0 ? genderCol : 4,
                    classNameCol >= 0 ? classNameCol : 5,
                    facultyCol >= 0 ? facultyCol : 6,
                    subjectCodeCol >= 0 ? subjectCodeCol : 7,
                    subjectNameCol >= 0 ? subjectNameCol : 8,
                    courseClassCodeCol >= 0 ? courseClassCodeCol : 9,
                    false
            );
        }

        return FullColumnLayout.defaultMergedLayout();
    }

    private StudentExcelRowDto mapRowToDto(Row row, FullColumnLayout layout) {
        String fullName;
        String middleName;
        String firstName;

        if (layout.splitNameColumns()) {
            middleName = getCellAt(row, layout.middleNameCol()).replaceAll("\\s+", " ").trim();
            firstName = getCellAt(row, layout.firstNameCol()).replaceAll("\\s+", " ").trim();
            String explicitFull = getCellAt(row, layout.fullNameCol()).replaceAll("\\s+", " ").trim();
            if (!explicitFull.isEmpty()) {
                fullName = explicitFull;
            } else if (middleName.isEmpty()) {
                fullName = firstName;
            } else if (firstName.isEmpty()) {
                fullName = middleName;
            } else {
                fullName = middleName + " " + firstName;
            }
        } else {
            NameParts parts = splitName(getCellAt(row, layout.fullNameCol()));
            fullName = parts.fullName();
            middleName = parts.middleName();
            firstName = parts.firstName();
        }

        return StudentExcelRowDto.builder()
                .stt(parseInteger(getCellAt(row, layout.sttCol())))
                .studentCode(getCellAt(row, layout.studentCodeCol()))
                .fullName(fullName)
                .middleName(middleName)
                .firstName(firstName)
                .dateOfBirthStr(getCellAt(row, layout.dobCol()))
                .gender(getCellAt(row, layout.genderCol()))
                .className(getCellAt(row, layout.classNameCol()))
                .faculty(getCellAt(row, layout.facultyCol()))
                .subjectCode(getCellAt(row, layout.subjectCodeCol()))
                .subjectName(getCellAt(row, layout.subjectNameCol()))
                .courseClassCode(getCellAt(row, layout.courseClassCodeCol()))
                .build();
    }

    private String getCellAt(Row row, int colIndex) {
        if (colIndex < 0) {
            return "";
        }
        return getCellValue(row.getCell(colIndex));
    }

    private List<SimpleImportRow> parseCsvSimpleRows(MultipartFile file) {
        List<SimpleImportRow> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (lineNumber == 1 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                if (line.isBlank()) {
                    continue;
                }
                List<String> columns = splitCsvLine(line);
                if (lineNumber == 1 && isSimpleHeader(columns)) {
                    continue;
                }
                String mssv = columns.size() > 0 ? columns.get(0).trim() : "";
                String fullName = columns.size() > 1 ? columns.get(1).trim() : "";
                String subjectCode = columns.size() > 2 ? columns.get(2).trim() : "";
                rows.add(new SimpleImportRow(lineNumber, mssv, fullName, subjectCode));
            }
        } catch (IOException ex) {
            log.error("Lỗi khi đọc file CSV sinh viên: {}", ex.getMessage(), ex);
            throw new BusinessException("Lỗi xử lý file CSV sinh viên: " + ex.getMessage());
        }
        return rows;
    }

    private WorkbookRows<SimpleImportRow> parseExcelSimpleRows(MultipartFile file) {
        List<SimpleImportRow> rows = new ArrayList<>();
        Map<String,Integer> columns;
        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
            if (sheet == null || sheet.getLastRowNum() < 1) {
                throw new BusinessException("Tệp Excel danh sách sinh viên rỗng");
            }
            Row header = sheet.getRow(0);
            boolean hasHeader = header != null;
            boolean fullTemplate = hasHeader && ("stt".equalsIgnoreCase(getCellValue(header.getCell(0)))
                    || "mã sinh viên".equalsIgnoreCase(getCellValue(header.getCell(1)))
                    || "mssv".equalsIgnoreCase(getCellValue(header.getCell(1))));
            FullColumnLayout layout = hasHeader ? detectColumnLayout(header) : FullColumnLayout.defaultMergedLayout();
            boolean usesLayout = fullTemplate || layout.splitNameColumns() || layout.subjectCodeCol() >= 0;
            if (usesLayout) {
                columns = new LinkedHashMap<>(columnsFor(layout));
                columns.keySet().retainAll(Set.of("studentCode","fullName","middleName","firstName","subjectCode"));
            } else {
                columns = Map.of("studentCode",0,"fullName",1,"subjectCode",2);
            }

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (isRowEmpty(row)) {
                    continue;
                }
                String mssv;
                String name;
                String subject;

                if (usesLayout) {
                    mssv = getCellAt(row, layout.studentCodeCol());
                    if (layout.splitNameColumns()) {
                        String middle = getCellAt(row, layout.middleNameCol()).replaceAll("\\s+", " ").trim();
                        String first = getCellAt(row, layout.firstNameCol()).replaceAll("\\s+", " ").trim();
                        String explicitFull = layout.fullNameCol() >= 0 ? getCellAt(row, layout.fullNameCol()).replaceAll("\\s+", " ").trim() : "";
                        if (!explicitFull.isEmpty()) {
                            name = explicitFull;
                        } else if (middle.isEmpty()) {
                            name = first;
                        } else if (first.isEmpty()) {
                            name = middle;
                        } else {
                            name = middle + " " + first;
                        }
                    } else {
                        name = getCellAt(row, layout.fullNameCol());
                    }
                    subject = getCellAt(row, layout.subjectCodeCol());
                } else {
                    mssv = getCellValue(row.getCell(0));
                    name = getCellValue(row.getCell(1));
                    subject = getCellValue(row.getCell(2));
                }
                rows.add(new SimpleImportRow(r + 1, mssv, name, subject));
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Lỗi khi đọc file Excel sinh viên: {}", ex.getMessage(), ex);
            throw new BusinessException("Lỗi xử lý file Excel sinh viên: " + ex.getMessage());
        }
        return new WorkbookRows<>(rows, columns);
    }

    private Map<String,Integer> columnsFor(FullColumnLayout layout) {
        Map<String,Integer> columns = new LinkedHashMap<>();
        columns.put("stt",layout.sttCol());
        columns.put("studentCode",layout.studentCodeCol());
        // When only split names exist, correcting the given-name cell also restores the full name.
        columns.put("fullName",layout.fullNameCol() >= 0 ? layout.fullNameCol() : layout.firstNameCol());
        if (layout.middleNameCol() >= 0) columns.put("middleName",layout.middleNameCol());
        if (layout.fullNameCol() >= 0 && layout.firstNameCol() >= 0) columns.put("firstName",layout.firstNameCol());
        columns.put("dateOfBirth",layout.dobCol());
        columns.put("gender",layout.genderCol());
        columns.put("className",layout.classNameCol());
        columns.put("faculty",layout.facultyCol());
        columns.put("subjectCode",layout.subjectCodeCol());
        columns.put("subjectName",layout.subjectNameCol());
        columns.put("courseClassCode",layout.courseClassCodeCol());
        columns.entrySet().removeIf(entry -> entry.getValue() < 0);
        return columns;
    }

    private boolean isSimpleHeader(List<String> columns) {
        if (columns.isEmpty()) {
            return false;
        }
        String first = columns.get(0).trim().toLowerCase(Locale.ROOT);
        return first.equals("mssv") || first.equals("mã sinh viên") || first.equals("student_code") || first.equals("stt");
    }

    private List<String> splitCsvLine(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                tokens.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        tokens.add(current.toString().trim());
        return tokens;
    }

    private void validateDateOfBirth(String dateOfBirthStr, int rowNumber, List<ErrorDetail> errors) {
        if (dateOfBirthStr == null || dateOfBirthStr.isBlank()) {
            addError(errors, rowNumber, "dateOfBirth", dateOfBirthStr, "Ngày sinh không được để trống");
            return;
        }

        LocalDate dob;
        try {
            dob = LocalDate.parse(dateOfBirthStr.trim(), DATE_FORMATTER);
        } catch (DateTimeParseException ex) {
            addError(errors, rowNumber, "dateOfBirth", dateOfBirthStr,
                    "Ngày sinh không đúng định dạng (dd/MM/yyyy) hoặc không hợp lệ");
            return;
        }

        if (dob.isAfter(LocalDate.now())) {
            addError(errors, rowNumber, "dateOfBirth", dateOfBirthStr, "Ngày sinh không được ở tương lai");
            return;
        }

        int age = Period.between(dob, LocalDate.now()).getYears();
        if (age < 17 || age > 60) {
            addError(errors, rowNumber, "dateOfBirth", dateOfBirthStr,
                    "Tuổi sinh viên không hợp lệ (phải từ 17 đến 60 tuổi)");
        }
    }

    private void addError(List<ErrorDetail> errors, int rowNumber, String field, String rejectedValue, String reason) {
        errors.add(ErrorDetail.builder()
                .row(rowNumber)
                .field(field)
                .rejectedValue(rejectedValue)
                .reason(reason)
                .build());
    }

    public String getCellValue(Cell cell) {
        if (cell == null) {
            return "";
        }
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield DATE_FORMATTER.format(cell.getLocalDateTimeCellValue().toLocalDate());
                }
                yield new DecimalFormat("#").format(cell.getNumericCellValue());
            }
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case FORMULA -> {
                try {
                    yield cell.getStringCellValue().trim();
                } catch (IllegalStateException e) {
                    yield new DecimalFormat("#").format(cell.getNumericCellValue());
                }
            }
            default -> "";
        };
    }

    private Integer parseInteger(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private boolean isRowEmpty(Row row) {
        if (row == null) {
            return true;
        }
        for (int c = row.getFirstCellNum(); c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c);
            if (cell != null && !getCellValue(cell).isBlank()) {
                return false;
            }
        }
        return true;
    }
}
