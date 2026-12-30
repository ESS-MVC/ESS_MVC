package com.ess.modules.lecturer.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.exception.BusinessException;
import com.ess.common.util.StrictExcelHelper;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.dto.WorkbookValidation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class LecturerExcelImportService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    public static final String COL_TEACHER_CODE = "Mã GV";
    public static final String COL_FULL_NAME = "Họ và Tên";
    public static final String COL_FACULTY = "Khoa / Bộ môn";
    public static final String COL_EMAIL = "Email";
    public static final String COL_PHONE = "Số điện thoại";
    public static final String COL_MAX_DUTY_SLOTS = "Định mức";
    public static final String COL_DEPARTMENT_ID = "ID bộ môn";
    // Excel silently rounds numeric cells beyond 15 significant digits; use text above this threshold.
    private static final long MAX_EXACT_EXCEL_NUMERIC_ID = 999_999_999_999_999L;

    public static final List<String> REQUIRED_HEADERS = List.of(
            COL_TEACHER_CODE,
            COL_FULL_NAME,
            COL_FACULTY,
            COL_EMAIL,
            COL_PHONE,
            COL_MAX_DUTY_SLOTS
    );

    private static final Pattern QNU_EMAIL = Pattern.compile(LecturerDTO.QNU_EMAIL_REGEX);

    private final InvigilatorRepository invigilatorRepository;
    private final FacultyRepository facultyRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    public byte[] generateTemplate() {
        return StrictExcelHelper.buildTemplateBytes(
                "GiangVien",
                REQUIRED_HEADERS,
                List.of("GV101", "ThS. Nguyễn Văn Mẫu", "Công nghệ Thông tin", "nvmau@qnu.edu.vn", "0912345678", "8")
        );
    }

    private record Candidate(String code, String name, Long faculty, Long department,
                             String email, String phone, int quota) {
        Invigilator entity() {
            return Invigilator.builder().teacherCode(code).fullName(name).facultyId(faculty)
                    .departmentId(department).email(email).phone(phone).maxDutySlots(quota)
                    .isActive(true).build();
        }
    }

    private record ImportPlan(WorkbookValidation validation, List<Candidate> rows) {
        ImportPlan { rows = List.copyOf(rows); }
    }

    @Transactional(readOnly = true)
    public WorkbookValidation previewLecturersExcel(MultipartFile file) {
        return validateWorkbook(file).validation();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ExcelImportResultDTO importLecturersFromExcel(MultipartFile file) {
        lockSchedulingPolicy();
        if (roleRepository != null)
            roleRepository.lockAccountIdentifierNamespace().orElseThrow(() -> new BusinessException(503,"Thiếu khóa định danh tài khoản."));
        // Acquire the namespace before the first managed User read; READ_COMMITTED alone
        // cannot refresh a managed User in Hibernate's first-level cache.
        var plan = validateWorkbook(file);
        var validation = plan.validation();
        if (!validation.clean()) {
            triggerRollbackIfActive();
            return ExcelImportResultDTO.builder()
                    .totalRows(validation.totalRows()).importedRows(0).failedRows(validation.failedRows())
                    .errors(validation.errors()).build();
        }
        List<Invigilator> saved = invigilatorRepository.saveAll(plan.rows().stream().map(Candidate::entity).toList());
        provisionUsers(saved);
        log.info("Đã import thành công {} cán bộ coi thi từ Excel", saved.size());
        return ExcelImportResultDTO.builder().totalRows(validation.totalRows()).importedRows(saved.size())
                .failedRows(0).errors(List.of()).build();
    }

    private ImportPlan validateWorkbook(MultipartFile file) {
        StrictExcelHelper.validateExcelFile(file);

        // Use the same authoritative catalog as the native lecturer form. Read once per
        // validation; apply validates afresh while the scheduling mutation gate is held.
        List<Faculty> liveFaculties = facultyRepository.findAll();
        List<Invigilator> existingInvigilators = invigilatorRepository.findAll();
        Set<String> dbCodes = new HashSet<>();
        Set<String> dbEmails = new HashSet<>();
        for (Invigilator inv : existingInvigilators) {
            if (inv.getTeacherCode() != null) {
                dbCodes.add(inv.getTeacherCode().trim().toUpperCase(Locale.ROOT));
            }
            if (inv.getEmail() != null) {
                dbEmails.add(inv.getEmail().trim().toLowerCase(Locale.ROOT));
            }
        }

        List<Candidate> toSave = new ArrayList<>();
        Map<String, Integer> editableColumns = new LinkedHashMap<>();
        List<ErrorDetail> errors = new ArrayList<>();
        Set<String> fileCodes = new HashSet<>();
        Set<String> fileEmails = new HashSet<>();
        int totalRows = 0;

        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
            if (sheet == null || sheet.getPhysicalNumberOfRows() == 0) {
                throw new BusinessException("File Excel không có dữ liệu");
            }

            Map<String, Integer> headerMap = StrictExcelHelper.validateStrictHeaders(
                    sheet.getRow(0), REQUIRED_HEADERS, List.of(COL_DEPARTMENT_ID));
            editableColumns.put("teacherCode", headerMap.get(COL_TEACHER_CODE));
            editableColumns.put("fullName", headerMap.get(COL_FULL_NAME));
            editableColumns.put("facultyId", headerMap.get(COL_FACULTY));
            editableColumns.put("email", headerMap.get(COL_EMAIL));
            editableColumns.put("phone", headerMap.get(COL_PHONE));
            editableColumns.put("maxDutySlots", headerMap.get(COL_MAX_DUTY_SLOTS));
            if (headerMap.containsKey(COL_DEPARTMENT_ID)) {
                editableColumns.put("departmentId", headerMap.get(COL_DEPARTMENT_ID));
            }

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (StrictExcelHelper.isRowBlank(row, headerMap)) {
                    continue;
                }
                int excelRow = r + 1;
                StrictExcelHelper.assertNoExtraDataCells(row, headerMap, excelRow);
                totalRows++;

                String rawCode = StrictExcelHelper.getCellString(row, headerMap.get(COL_TEACHER_CODE));
                String rawName = StrictExcelHelper.getCellString(row, headerMap.get(COL_FULL_NAME));
                String rawFaculty = StrictExcelHelper.getCellString(row, headerMap.get(COL_FACULTY));
                String rawEmail = StrictExcelHelper.getCellString(row, headerMap.get(COL_EMAIL));
                String rawPhone = StrictExcelHelper.getCellString(row, headerMap.get(COL_PHONE));
                String rawQuota = StrictExcelHelper.getCellString(row, headerMap.get(COL_MAX_DUTY_SLOTS));

                int rowErrorsBefore = errors.size();

                String normalizedCode = rawCode.toUpperCase(Locale.ROOT);
                if (normalizedCode.isEmpty()) {
                    errors.add(error(excelRow, "teacherCode", rawCode, "Mã giảng viên không được để trống"));
                } else if (dbCodes.contains(normalizedCode)) {
                    errors.add(error(excelRow, "teacherCode", rawCode,
                            "Mã giảng viên '" + normalizedCode + "' đã tồn tại trong hệ thống (trùng lặp)"));
                } else if (!fileCodes.add(normalizedCode)) {
                    errors.add(error(excelRow, "teacherCode", rawCode,
                            "Mã giảng viên '" + normalizedCode + "' bị trùng lặp trong file Excel"));
                }

                if (!normalizedCode.isEmpty() && userRepository != null
                        && userRepository.findByUsername(normalizedCode)
                                .filter(user -> !LecturerService.hasTeacherRole(user)).isPresent()) {
                    errors.add(error(excelRow, "teacherCode", rawCode,
                            "Mã giảng viên trùng với tài khoản không có vai trò giảng viên."));
                }

                if (rawName.isEmpty()) {
                    errors.add(error(excelRow, "fullName", rawName, "Họ và tên giảng viên không được để trống"));
                }

                Long departmentId = readDepartmentId(row, headerMap.get(COL_DEPARTMENT_ID), excelRow, errors);
                Long facultyId = resolveFacultyId(rawFaculty, liveFaculties);
                if (facultyId == null) {
                    errors.add(error(excelRow, "facultyId", rawFaculty,
                            "Khoa không hợp lệ hoặc chưa có ánh xạ HC-06 đã xác minh; nhập ID, mã hoặc tên trong danh mục khoa."));
                }

                String normalizedEmail = rawEmail.toLowerCase(Locale.ROOT);
                if (normalizedEmail.isEmpty()) {
                    errors.add(error(excelRow, "email", rawEmail, "Email không được để trống"));
                } else if (!QNU_EMAIL.matcher(normalizedEmail).matches()) {
                    errors.add(error(excelRow, "email", rawEmail, "Email giảng viên phải có đuôi @qnu.edu.vn"));
                } else if (dbEmails.contains(normalizedEmail)) {
                    errors.add(error(excelRow, "email", rawEmail,
                            "Email '" + normalizedEmail + "' đã tồn tại trong hệ thống (trùng lặp)"));
                } else if (!fileEmails.add(normalizedEmail)) {
                    errors.add(error(excelRow, "email", rawEmail,
                            "Email '" + normalizedEmail + "' bị trùng lặp trong file Excel"));
                }

                Integer quota = parseQuota(rawQuota);
                if (quota == null) {
                    errors.add(error(excelRow, "maxDutySlots", rawQuota,
                            "Định mức phải là số nguyên từ 1 đến 30"));
                }

                if (errors.size() == rowErrorsBefore) {
                    toSave.add(new Candidate(normalizedCode, rawName, facultyId, departmentId, normalizedEmail,
                            rawPhone.isEmpty() ? null : rawPhone, quota));
                }
            }
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new BusinessException("Không thể đọc file Excel. Vui lòng kiểm tra định dạng tệp.");
        }

        if (totalRows == 0) {
            throw new BusinessException("File Excel không chứa dòng dữ liệu nào");
        }

        return new ImportPlan(WorkbookValidation.from(totalRows, editableColumns, errors), toSave);
    }

    private void provisionUsers(List<Invigilator> saved) {
        if (userRepository == null || roleRepository == null || passwordEncoder == null || saved.isEmpty()) {
            return;
        }
        Role teacherRole = roleRepository.findByRoleName("ROLE_TEACHER")
                .orElseGet(() -> roleRepository.save(new Role(null, "ROLE_TEACHER")));

        List<User> newUsers = new ArrayList<>();
        for (Invigilator inv : saved) {
            var existing = userRepository.findByUsername(inv.getTeacherCode());
            if (existing.isPresent() && !LecturerService.hasTeacherRole(existing.get())) {
                throw new BusinessException("Mã giảng viên trùng với tài khoản không có vai trò giảng viên.");
            }
            if (existing.isEmpty()) {
                newUsers.add(User.builder()
                        .username(inv.getTeacherCode())
                        .fullName(inv.getFullName())
                        .email(inv.getEmail())
                        .passwordHash(passwordEncoder.encode(java.util.UUID.randomUUID().toString()))
                        .role(teacherRole)
                        .isLocked(false)
                        .failedAttempts(0)
                        .build());
            }
        }
        if (!newUsers.isEmpty()) {
            List<String> identifiers=new ArrayList<>();
            for (User user:newUsers) { identifiers.add(user.getUsername()); identifiers.add(user.getEmail()); }
            UserRepository.checkNewIdentifiers(userRepository, identifiers);
            userRepository.saveAll(newUsers);
            userRepository.flush();
            UserRepository.checkPersistedCrossColumnIdentifiers(userRepository, identifiers);
        }
    }

    private Long readDepartmentId(Row row, Integer column, int excelRow, List<ErrorDetail> errors) {
        if (column == null) return null;
        Cell cell = row.getCell(column, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        String raw = StrictExcelHelper.getCellString(row, column);
        if (cell.getCellType() == CellType.STRING) {
            if (raw.isEmpty()) return null;
            if (raw.matches("[0-9]{1,19}")) {
                try {
                    long id = Long.parseLong(raw);
                    if (id > 0) return id;
                } catch (NumberFormatException ignored) {
                    // Reject overflow rather than accept a rounded identifier.
                }
            }
        } else if (cell.getCellType() == CellType.NUMERIC) {
            double value = cell.getNumericCellValue();
            if (value >= 1 && value <= MAX_EXACT_EXCEL_NUMERIC_ID && value == Math.floor(value)) {
                return (long) value;
            }
        }
        errors.add(error(excelRow, "departmentId", raw,
                "ID bộ môn phải là số nguyên dương; nhập dưới dạng văn bản nếu dài hơn 15 chữ số"));
        return null;
    }

    private Long resolveFacultyId(String raw, List<Faculty> liveFaculties) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        List<Faculty> exact;
        if (value.matches("[0-9]+")) {
            try {
                long id = Long.parseLong(value);
                exact = liveFaculties.stream().filter(f -> Long.valueOf(id).equals(f.getId())).toList();
            } catch (NumberFormatException ex) {
                return null;
            }
        } else {
            String folded = SubjectPolicy.fold(value);
            exact = liveFaculties.stream().filter(f -> folded.equals(SubjectPolicy.fold(f.getCode()))
                    || folded.equals(SubjectPolicy.fold(f.getName()))).toList();
        }
        // A known exact catalog value must not silently fall back to an old alias
        // or a different faculty. Numeric fields and ambiguous names fail closed.
        if (exact.size() > 1) return null;
        if (exact.size() == 1) {
            Faculty faculty = exact.getFirst();
            Long legacyId = SubjectPolicy.resolveV23FacultyIdFromText(value);
            if (legacyId != null && !legacyId.equals(faculty.getId())) return null;
            return verifiedFacultyId(faculty);
        }
        if (value.matches("[0-9]+")) return null;

        // Preserve historical V23 alias input when no catalog name/code matched;
        // do not infer a new faculty ID from an unfamiliar name or accept an alias
        // from a different HC-06 group (e.g. an extended education faculty).
        Long legacyId = SubjectPolicy.resolveV23FacultyIdFromText(value);
        if (legacyId == null || !java.util.Objects.equals(SubjectPolicy.toSolverFacultyId(legacyId),
                SubjectPolicy.resolveSubjectSolverFacultyId(value))) return null;
        return liveFaculties.stream().filter(f -> legacyId.equals(f.getId()))
                .findFirst().map(this::verifiedFacultyId).orElse(null);
    }

    private Long verifiedFacultyId(Faculty faculty) {
        Long solverId = SubjectPolicy.toSolverFacultyId(faculty.getId());
        // The live catalog alone does not extend the agreed HC-06 identity mapping.
        // An unsupported ID (or a renamed/misassigned faculty) must not be guessed.
        return solverId != null && solverId.equals(SubjectPolicy.resolveSubjectSolverFacultyId(faculty.getName()))
                ? faculty.getId() : null;
    }

    private Integer parseQuota(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return (val >= 1 && val <= 30) ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private ErrorDetail error(int row, String field, Object rejectedValue, String reason) {
        return ErrorDetail.builder()
                .row(row)
                .field(field)
                .rejectedValue(rejectedValue)
                .reason(reason)
                .build();
    }

    private void triggerRollbackIfActive() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (NoTransactionException ignored) {
        }
    }
}
