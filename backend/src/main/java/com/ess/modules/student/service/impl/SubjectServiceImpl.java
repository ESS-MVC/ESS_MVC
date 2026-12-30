package com.ess.modules.student.service.impl;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.constraint.service.ExamStaffingPolicy;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.common.util.StrictExcelHelper;
import com.ess.common.util.CampusCatalogPolicy;
import com.ess.common.util.ExamDurationPolicy;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.service.CatalogIdentityGuard;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.SubjectService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class SubjectServiceImpl implements SubjectService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    public static final String COL_CODE = "Mã môn học";
    public static final String COL_NAME = "Tên môn học";
    public static final String COL_FACULTY = "Khoa quản lý";
    public static final String COL_EXAM_FORMAT = "Hình thức thi";
    public static final String COL_SPECIAL_ROOM = "Yêu cầu phòng";
    public static final String COL_DURATION = "Thời lượng (phút)";
    public static final String COL_EXPECTED_STUDENTS = "Sĩ số dự kiến";
    public static final String COL_IS_GENERAL = "Môn đại cương";

    public static final List<String> REQUIRED_HEADERS = List.of(
            COL_CODE,
            COL_NAME,
            COL_FACULTY,
            COL_EXAM_FORMAT,
            COL_SPECIAL_ROOM,
            COL_DURATION,
            COL_EXPECTED_STUDENTS,
            COL_IS_GENERAL
    );

    public static final String COL_RESPONSIBLE_DEPARTMENT = "responsible_department_id";
    public static final List<String> EXTENDED_HEADERS = java.util.stream.Stream.concat(
            REQUIRED_HEADERS.stream(), java.util.stream.Stream.of(COL_RESPONSIBLE_DEPARTMENT)).toList();
    // Excel numeric cells do not preserve more than 15 significant decimal digits.
    private static final long MAX_EXACT_EXCEL_ID = 999_999_999_999_999L;

    private static final String DRAWING_FORMAT_CONFLICT =
            "Phòng vẽ (DRAWING) không tương thích với hình thức thi phòng máy";

    private final SubjectRepository subjectRepository;
    private final RoomRepository roomRepository;
    private final StudentRegistrationRepository registrationRepository;
    @lombok.NonNull
    private final CatalogIdentityGuard catalogIdentityGuard;

    @Override
    @Transactional(readOnly = true)
    public List<SubjectDTO> getAllSubjects() {
        return subjectRepository.findAll(Sort.by("subjectCode").ascending()).stream()
                .map(this::toDTO)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubjectDTO> searchSubjects(String faculty, String examFormat) {
        Pageable pageable = PageRequest.of(0, Integer.MAX_VALUE, Sort.by("subjectCode").ascending());
        return subjectRepository.search(normalizeFilter(faculty), normalizeFilter(examFormat), pageable)
                .getContent().stream()
                .map(this::toDTO)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<SubjectDTO> searchSubjectsPaged(String faculty, String examFormat, int page, int size) {
        return searchSubjectsPaged(faculty, examFormat, null, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<SubjectDTO> searchSubjectsPaged(String faculty, String examFormat, String keyword, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 200);
        PageRequest pageable = PageRequest.of(safePage, safeSize, Sort.by("subjectCode").ascending());
        String normalizedFaculty = normalizeFilter(faculty);
        String normalizedFormat = normalizeFilter(examFormat);
        String search = normalizeFilter(keyword);
        Page<Subject> result;
        if (search == null) {
            result = subjectRepository.search(normalizedFaculty, normalizedFormat, pageable);
        } else {
            String pattern = "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            result = subjectRepository.searchWithKeyword(normalizedFaculty, normalizedFormat, pattern, pageable);
        }
        return PageResponse.<SubjectDTO>builder()
                .items(result.getContent().stream().map(this::toDTO).toList())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    private String normalizeFilter(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubjectDTO createSubject(SubjectDTO dto) {
        lockSchedulingPolicy();
        String code = dto.getSubjectCode().trim().toUpperCase(Locale.ROOT);
        if (subjectRepository.findBySubjectCode(code).isPresent()) {
            throw new BusinessException(409, "Mã môn học '" + code + "' đã tồn tại trong hệ thống");
        }
        String examFormat = normalizeExamFormat(dto.getExamFormat());
        if ("THEORY".equals(examFormat)) throw new BusinessException(ExamStaffingPolicy.SELECT_EXPLICIT_FORMAT);
        String specialRoom = normalizeSpecialRoom(dto.getSpecialRoomRequirement());
        validateExamFormatAndRoom(examFormat, specialRoom);
        if (!CampusCatalogPolicy.validSubjectRoomPair(examFormat, specialRoom)) {
            throw new BusinessException(CampusCatalogPolicy.SUBJECT_ROOM_ERROR);
        }

        if (!ExamDurationPolicy.allowed(dto.getDefaultDuration())) {
            throw new BusinessException(ExamDurationPolicy.ERROR);
        }
        Subject entity = Subject.builder()
                .subjectCode(code)
                .subjectName(dto.getSubjectName().trim())
                .faculty(dto.getFaculty().trim())
                .examFormat(examFormat)
                .specialRoomRequirement(specialRoom)
                .defaultDuration(dto.getDefaultDuration())
                .expectedStudents(dto.getExpectedStudents())
                .isGeneral(dto.isGeneral())
                .responsibleDepartmentId(validDepartment(dto.getResponsibleDepartmentId()))
                .build();
        return toDTO(subjectRepository.save(entity));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubjectDTO updateSubject(Long id, SubjectDTO dto) {
        lockSchedulingPolicy();
        // Serialize edits for the same subject before reading optional fields that can be omitted.
        Subject entity = subjectRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy môn học với ID: " + id));
        String code = dto.getSubjectCode().trim().toUpperCase(Locale.ROOT);
        subjectRepository.findBySubjectCode(code)
                .filter(existing -> !existing.getId().equals(id))
                .ifPresent(existing -> {
                    throw new BusinessException(409, "Mã môn học '" + code + "' đã tồn tại trong hệ thống");
                });
        String examFormat = normalizeExamFormat(dto.getExamFormat());
        if ("THEORY".equals(examFormat) && !"THEORY".equals(parseExamFormat(entity.getExamFormat()))) {
            throw new BusinessException(ExamStaffingPolicy.SELECT_EXPLICIT_FORMAT);
        }
        String specialRoom = normalizeSpecialRoom(dto.getSpecialRoomRequirement());
        boolean unchangedPair = CampusCatalogPolicy.unchangedSubjectRoomPair(
                parseExamFormat(entity.getExamFormat()), parseSpecialRoom(entity.getSpecialRoomRequirement()),
                examFormat, specialRoom);
        if (!unchangedPair) {
            validateExamFormatAndRoom(examFormat, specialRoom);
            if (!CampusCatalogPolicy.validSubjectRoomPair(examFormat, specialRoom)) {
                throw new BusinessException(CampusCatalogPolicy.SUBJECT_ROOM_ERROR);
            }
        }

        Integer proposedDuration = dto.getDefaultDuration();
        if (proposedDuration != null
                && !ExamDurationPolicy.validChange(entity.getDefaultDuration(), proposedDuration)) {
            throw new BusinessException(ExamDurationPolicy.ERROR);
        }
        catalogIdentityGuard.requireSubjectCodeChangeAllowed(id, entity.getSubjectCode(), code);
        entity.setSubjectCode(code);
        entity.setSubjectName(dto.getSubjectName().trim());
        entity.setFaculty(dto.getFaculty().trim());
        if (!unchangedPair) {
            entity.setExamFormat(examFormat);
            entity.setSpecialRoomRequirement(specialRoom);
        }
        if (proposedDuration != null) entity.setDefaultDuration(proposedDuration);
        entity.setExpectedStudents(dto.getExpectedStudents());
        entity.setGeneral(dto.isGeneral());
        if (dto.isResponsibleDepartmentIdSupplied() || dto.getResponsibleDepartmentId() != null) {
            entity.setResponsibleDepartmentId(validDepartment(dto.getResponsibleDepartmentId()));
        }
        return toDTO(subjectRepository.save(entity));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSubject(Long id) {
        lockSchedulingPolicy();
        Subject entity = subjectRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy môn học với ID: " + id));
        catalogIdentityGuard.requireSubjectDeleteAllowed(id, entity.getSubjectCode());
        subjectRepository.delete(entity);
    }

    @Override
    public byte[] generateImportTemplate() {
        return generateImportTemplate(false);
    }

    @Override
    public byte[] generateImportTemplate(boolean includeResponsibleDepartment) {
        var sample = new ArrayList<>(List.of("IT3011", "Cấu trúc dữ liệu và giải thuật", "Công nghệ Thông tin",
                "MULTIPLE_CHOICE", "NONE", "90", "120", "Không"));
        if (includeResponsibleDepartment) sample.add("");
        return StrictExcelHelper.buildTemplateBytes("MonHoc", subjectExcelHeaders(includeResponsibleDepartment), sample);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportSubjectsExcel(String faculty, String examFormat) {
        return exportSubjectsExcel(faculty, examFormat, false);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportSubjectsExcel(String faculty, String examFormat, boolean includeResponsibleDepartment) {
        List<List<String>> rows = searchSubjects(faculty, examFormat).stream()
                .<List<String>>map(subject -> {
                    List<String> row = new ArrayList<>(List.of(subject.getSubjectCode(), subject.getSubjectName(),
                            subject.getFaculty(), subject.getExamFormat(), subject.getSpecialRoomRequirement(),
                            Integer.toString(subject.getDefaultDuration()), Integer.toString(subject.getExpectedStudents()),
                            subject.isGeneral() ? "Có" : "Không"));
                    if (includeResponsibleDepartment) {
                        Long department = subject.getResponsibleDepartmentId();
                        row.add(department == null ? "" : department.toString());
                    }
                    return row;
                }).toList();
        return StrictExcelHelper.buildWorkbookBytes("MonHoc", subjectExcelHeaders(includeResponsibleDepartment), rows);
    }

    private static List<String> subjectExcelHeaders(boolean includeResponsibleDepartment) {
        return includeResponsibleDepartment ? EXTENDED_HEADERS : REQUIRED_HEADERS;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExcelImportResultDTO importSubjectsFromExcel(MultipartFile file) {
        return importSubjectsFromExcelStrict(file);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExcelImportResultDTO importCampusSubjectsFromExcel(MultipartFile file) {
        return importSubjectsFromExcelStrict(file);
    }

    private ExcelImportResultDTO importSubjectsFromExcelStrict(MultipartFile file) {
        lockSchedulingPolicy();
        SubjectWorkbookPlan plan = parseSubjectsExcel(file);
        WorkbookValidation validation = plan.validation();
        if (!validation.issues().isEmpty()) {
            triggerRollbackIfActive();
            return ExcelImportResultDTO.builder().totalRows(validation.totalRows()).importedRows(0)
                    .failedRows(validation.failedRows()).errors(validation.errors()).build();
        }
        List<Subject> saved = subjectRepository.saveAll(plan.rows().stream().map(SubjectWorkbookRow::entity).toList());
        log.info("Đã import thành công {} môn học từ Excel", saved.size());
        return ExcelImportResultDTO.builder().totalRows(validation.totalRows()).importedRows(saved.size())
                .failedRows(0).errors(List.of()).build();
    }

    @Override
    @Transactional(readOnly = true)
    public WorkbookValidation previewSubjectsExcel(MultipartFile file) {
        return parseSubjectsExcel(file).validation();
    }

    private record SubjectWorkbookRow(String code, String name, String faculty, String examFormat,
            String specialRoom, int duration, int expected, boolean general, Long department) {
        Subject entity() {
            return Subject.builder().subjectCode(code).subjectName(name).faculty(faculty).examFormat(examFormat)
                    .specialRoomRequirement(specialRoom).defaultDuration(duration).expectedStudents(expected)
                    .isGeneral(general).responsibleDepartmentId(department).build();
        }
    }
    private record SubjectWorkbookPlan(List<SubjectWorkbookRow> rows, WorkbookValidation validation) {
        SubjectWorkbookPlan { rows = List.copyOf(rows); }
    }

    private SubjectWorkbookPlan parseSubjectsExcel(MultipartFile file) {
        StrictExcelHelper.validateExcelFile(file);

        Set<String> dbCodes = new HashSet<>();
        for (Subject s : subjectRepository.findAll()) {
            if (s.getSubjectCode() != null) {
                dbCodes.add(s.getSubjectCode().trim().toUpperCase(Locale.ROOT));
            }
        }

        List<SubjectWorkbookRow> toSave = new ArrayList<>();
        List<ErrorDetail> errors = new ArrayList<>();
        Map<String,Integer> columns = new java.util.LinkedHashMap<>();
        Set<String> fileCodes = new HashSet<>();
        int totalRows = 0;

        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getNumberOfSheets() > 0 ? workbook.getSheetAt(0) : null;
            if (sheet == null || sheet.getPhysicalNumberOfRows() == 0) {
                throw new BusinessException("File Excel không có dữ liệu");
            }

            Row header = sheet.getRow(0);
            boolean includeDepartment = header != null && java.util.stream.IntStream.range(0, header.getLastCellNum())
                    .anyMatch(c -> COL_RESPONSIBLE_DEPARTMENT.equalsIgnoreCase(StrictExcelHelper.getCellString(header, c)));
            Map<String, Integer> headerMap = StrictExcelHelper.validateStrictHeaders(header,
                    subjectExcelHeaders(includeDepartment));
            columns.put("subjectCode",headerMap.get(COL_CODE)); columns.put("subjectName",headerMap.get(COL_NAME));
            columns.put("faculty",headerMap.get(COL_FACULTY)); columns.put("examFormat",headerMap.get(COL_EXAM_FORMAT));
            columns.put("specialRoomRequirement",headerMap.get(COL_SPECIAL_ROOM)); columns.put("defaultDuration",headerMap.get(COL_DURATION));
            columns.put("expectedStudents",headerMap.get(COL_EXPECTED_STUDENTS)); columns.put("isGeneral",headerMap.get(COL_IS_GENERAL));
            if (includeDepartment) columns.put("responsibleDepartmentId",headerMap.get(COL_RESPONSIBLE_DEPARTMENT));

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (StrictExcelHelper.isRowBlank(row, headerMap)) {
                    continue;
                }
                int excelRow = r + 1;
                StrictExcelHelper.assertNoExtraDataCells(row, headerMap, excelRow);
                totalRows++;

                String rawCode = StrictExcelHelper.getCellString(row, headerMap.get(COL_CODE));
                String rawName = StrictExcelHelper.getCellString(row, headerMap.get(COL_NAME));
                String rawFaculty = StrictExcelHelper.getCellString(row, headerMap.get(COL_FACULTY));
                String rawFormat = StrictExcelHelper.getCellString(row, headerMap.get(COL_EXAM_FORMAT));
                String rawRoom = StrictExcelHelper.getCellString(row, headerMap.get(COL_SPECIAL_ROOM));
                String rawDuration = StrictExcelHelper.getCellString(row, headerMap.get(COL_DURATION));
                String rawExpected = StrictExcelHelper.getCellString(row, headerMap.get(COL_EXPECTED_STUDENTS));
                String rawGeneral = StrictExcelHelper.getCellString(row, headerMap.get(COL_IS_GENERAL));

                int errorsBefore = errors.size();
                Long department = null;
                if (includeDepartment) {
                    int column = headerMap.get(COL_RESPONSIBLE_DEPARTMENT);
                    try {
                        department = parseExcelDepartment(row.getCell(column));
                    } catch (NumberFormatException ex) {
                        errors.add(error(excelRow, "responsibleDepartmentId",
                                StrictExcelHelper.getCellString(row, column),
                                "ID bộ môn phải là số nguyên dương (BIGINT); dùng ô văn bản cho ID trên 15 chữ số."));
                    }
                }

                String normalizedCode = rawCode.toUpperCase(Locale.ROOT);
                if (normalizedCode.isEmpty()) {
                    errors.add(error(excelRow, "subjectCode", rawCode, "Mã môn học không được để trống"));
                } else if (dbCodes.contains(normalizedCode)) {
                    errors.add(error(excelRow, "subjectCode", rawCode,
                            "Mã môn học '" + normalizedCode + "' đã tồn tại trong hệ thống (trùng lặp)"));
                } else if (!fileCodes.add(normalizedCode)) {
                    errors.add(error(excelRow, "subjectCode", rawCode,
                            "Mã môn học '" + normalizedCode + "' bị trùng lặp trong file Excel"));
                }

                if (rawName.isEmpty()) {
                    errors.add(error(excelRow, "subjectName", rawName, "Tên môn học không được để trống"));
                }
                if (rawFaculty.isEmpty()) {
                    errors.add(error(excelRow, "faculty", rawFaculty, "Khoa quản lý không được để trống"));
                }

                String examFormat = parseExamFormat(rawFormat);
                if (examFormat == null) {
                    errors.add(error(excelRow, "examFormat", rawFormat,
                            "Hình thức thi không hợp lệ (COMPUTER_PRACTICE, ORAL, ESSAY, MULTIPLE_CHOICE)"));
                } else if ("THEORY".equals(examFormat)) {
                    errors.add(error(excelRow, "examFormat", rawFormat, ExamStaffingPolicy.SELECT_EXPLICIT_FORMAT));
                }

                String specialRoom = parseSpecialRoom(rawRoom);
                if (specialRoom == null) {
                    errors.add(error(excelRow, "specialRoomRequirement", rawRoom,
                            "Yêu cầu phòng không hợp lệ (NONE, LAB, COMPUTER_ROOM, SPECIAL_ROOM, DRAWING)"));
                }

                if (ExamRoomPolicy.hasConflictingDrawingRequirement(examFormat, specialRoom)) {
                    errors.add(error(excelRow, "specialRoomRequirement", rawRoom, DRAWING_FORMAT_CONFLICT));
                } else if (SubjectPolicy.isComputerPracticeFormat(examFormat) && "NONE".equals(specialRoom)) {
                    errors.add(error(excelRow, "specialRoomRequirement", rawRoom,
                            "Môn thi Thực hành máy tính bắt buộc sử dụng phòng thực hành (LAB)"));
                } else if (examFormat != null && !"THEORY".equals(examFormat)
                        && specialRoom != null && !CampusCatalogPolicy.validSubjectRoomPair(examFormat, specialRoom)) {
                    errors.add(error(excelRow, "specialRoomRequirement", rawRoom, CampusCatalogPolicy.SUBJECT_ROOM_ERROR));
                }

                Integer duration = parseIntMin(rawDuration, 0);
                if (!ExamDurationPolicy.allowed(duration)) {
                    errors.add(error(excelRow, "defaultDuration", rawDuration, ExamDurationPolicy.ERROR));
                }

                Integer expected = parseIntMin(rawExpected, 0);
                if (expected == null) {
                    errors.add(error(excelRow, "expectedStudents", rawExpected,
                            "Sĩ số dự kiến phải là số nguyên lớn hơn hoặc bằng 0"));
                }

                Boolean isGeneral = parseBoolean(rawGeneral);
                if (isGeneral == null) {
                    errors.add(error(excelRow, "isGeneral", rawGeneral,
                            "Môn đại cương không hợp lệ (nhập Có/Không hoặc TRUE/FALSE)"));
                }

                if (errors.size() == errorsBefore) {
                    toSave.add(new SubjectWorkbookRow(normalizedCode,rawName,rawFaculty,examFormat,
                            specialRoom,duration,expected,isGeneral,department));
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

        return new SubjectWorkbookPlan(toSave,WorkbookValidation.from(totalRows,columns,errors));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WarningScope> resourceWarningScopes() {
        return registrationRepository.findResourceWarningScopes().stream()
                .map(row -> new WarningScope(((Number) row[0]).longValue(), (String) row[1], (String) row[2]))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubjectResourceWarningDTO> checkSpecialRoomShortages(String academicTerm, Long scheduleId) {
        if (academicTerm == null || academicTerm.isBlank() || scheduleId == null || scheduleId <= 0
                || resourceWarningScopes().stream().noneMatch(scope -> scheduleId.equals(scope.id())
                    && academicTerm.equals(scope.academicTerm()))) {
            throw new BusinessException(400, "Kỳ thi và phiên bản lịch không hợp lệ hoặc không khớp.");
        }
        List<Subject> specialSubjects = subjectRepository.findAll(Sort.by("subjectCode").ascending()).stream()
                .filter(s -> ExamRoomPolicy.roomNeed(s) != ExamRoomPolicy.RoomNeed.ANY)
                .toList();

        if (specialSubjects.isEmpty()) return List.of();

        Map<Long, Integer> actualBySubject = new HashMap<>();
        List<Long> subjectIds = specialSubjects.stream().map(Subject::getId).toList();
        for (Object[] row : registrationRepository.countRegistrationsBySubjectIdsInSchedule(subjectIds, academicTerm, scheduleId)) {
            if (row != null && row.length >= 2 && row[0] instanceof Number subjectId) {
                long count = row[1] instanceof Number number ? number.longValue() : 0L;
                actualBySubject.put(subjectId.longValue(), Math.toIntExact(count));
            }
        }

        Map<String, Integer> capacityByType = new HashMap<>();
        List<SubjectResourceWarningDTO> warnings = new ArrayList<>();
        for (Subject s : specialSubjects) {
            String requiredType = switch (ExamRoomPolicy.roomNeed(s).name()) {
                case "LAB", "PRACTICAL_LAB" -> "LAB";
                case "COMPUTER_ROOM" -> "COMPUTER_ROOM";
                default -> "CONFLICTING";
            };
            boolean conflict = "CONFLICTING".equals(requiredType);
            int available = conflict ? 0 : capacityByType.computeIfAbsent(requiredType,
                    type -> safeCapacity(List.of(type)));
            Integer actual = actualBySubject.get(s.getId());
            Integer shortage = actual == null ? null : Math.max(0, actual - available);
            warnings.add(SubjectResourceWarningDTO.builder()
                    .subjectId(s.getId())
                    .subjectCode(s.getSubjectCode())
                    .subjectName(s.getSubjectName())
                    .requiredType(requiredType)
                    .expectedStudents(s.getExpectedStudents())
                    .actualStudents(actual)
                    .availableCapacity(available)
                    .shortage(shortage)
                    .build());
        }
        return warnings;
    }

    private SubjectDTO toDTO(Subject s) {
        return SubjectDTO.builder()
                .id(s.getId())
                .subjectCode(s.getSubjectCode())
                .subjectName(s.getSubjectName())
                .faculty(s.getFaculty() != null ? s.getFaculty() : "Chung")
                .examFormat(s.getExamFormat() != null ? s.getExamFormat() : "THEORY")
                .specialRoomRequirement(s.getSpecialRoomRequirement() != null ? s.getSpecialRoomRequirement() : "NONE")
                .defaultDuration(s.getDefaultDuration())
                .expectedStudents(s.getExpectedStudents())
                .isGeneral(s.isGeneral())
                .responsibleDepartmentId(s.getResponsibleDepartmentId())
                .build();
    }

    private static Long validDepartment(Long id) {
        if (id != null && id <= 0) throw new BusinessException("ID bộ môn phải là số nguyên dương.");
        return id;
    }

    private static Long parseExcelDepartment(Cell cell) {
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case BLANK -> null;
            case STRING -> {
                String text = cell.getStringCellValue().strip();
                if (text.isEmpty()) yield null;
                if (!text.matches("[0-9]{1,19}")) throw new NumberFormatException();
                long id = Long.parseLong(text);
                if (id <= 0) throw new NumberFormatException();
                yield id;
            }
            case NUMERIC -> {
                double number = cell.getNumericCellValue();
                if (DateUtil.isCellDateFormatted(cell) || !Double.isFinite(number) || number <= 0
                        || number > MAX_EXACT_EXCEL_ID || number != Math.rint(number)) {
                    throw new NumberFormatException();
                }
                yield (long) number;
            }
            // Formulas, boolean and error cells are not exact business identifiers.
            default -> throw new NumberFormatException();
        };
    }

    private void validateExamFormatAndRoom(String examFormat, String specialRoomRequirement) {
        if (ExamRoomPolicy.hasConflictingDrawingRequirement(examFormat, specialRoomRequirement)) {
            throw new BusinessException(DRAWING_FORMAT_CONFLICT);
        }
        if (SubjectPolicy.isComputerPracticeFormat(examFormat) && "NONE".equals(specialRoomRequirement)) {
            throw new BusinessException("Môn thi Thực hành máy tính bắt buộc sử dụng phòng thực hành (LAB)");
        }
    }

    private int safeCapacity(List<String> roomTypes) {
        Long total = roomRepository.sumActiveCapacityByRoomTypes(roomTypes);
        return total != null ? Math.toIntExact(total) : 0;
    }

    private String normalizeExamFormat(String raw) {
        String parsed = parseExamFormat(raw);
        if (parsed == null) {
            throw new BusinessException("Hình thức thi không hợp lệ: " + raw);
        }
        return parsed;
    }

    private String normalizeSpecialRoom(String raw) {
        String parsed = parseSpecialRoom(raw);
        if (parsed == null) {
            throw new BusinessException("Yêu cầu phòng không hợp lệ: " + raw);
        }
        return parsed;
    }

    private String parseExamFormat(String raw) {
        return SubjectPolicy.parseExamFormat(raw);
    }

    private String parseSpecialRoom(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (RoomType.DRAWING.name().equals(upper) || upper.equals("PHÒNG VẼ") || upper.equals("PHONG VE"))
            return RoomType.DRAWING.name();
        if (upper.equals("NONE") || upper.contains("TIÊU CHUẨN") || upper.equals("KHÔNG")) return "NONE";
        if (upper.equals("LAB") || upper.contains("LAB") || upper.contains("THỰC HÀNH")) return "LAB";
        if (upper.equals("COMPUTER_ROOM") || upper.contains("MÁY TÍNH")) return "COMPUTER_ROOM";
        if (upper.equals("SPECIAL_ROOM") || upper.contains("ĐẶC THÙ")) return "SPECIAL_ROOM";
        return null;
    }

    private Integer parseIntMin(String raw, int min) {
        if (raw == null || raw.isBlank()) return null;
        try {
            int val = Integer.parseInt(raw.trim());
            return val >= min ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Boolean parseBoolean(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (lower.equals("true") || lower.equals("có") || lower.equals("co") || lower.equals("1") || lower.equals("yes")) {
            return true;
        }
        if (lower.equals("false") || lower.equals("không") || lower.equals("khong") || lower.equals("0") || lower.equals("no")) {
            return false;
        }
        return null;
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
