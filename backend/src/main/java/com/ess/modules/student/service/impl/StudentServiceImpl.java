package com.ess.modules.student.service.impl;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ScheduleEditPolicy;
import com.ess.modules.schedule.service.SeatingRollCallService;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentExcelRowDto;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.StudentScopedPreview;
import com.ess.modules.room.dto.WorkbookValidation;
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
import com.ess.modules.student.service.StudentAccountProvisioningService;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentFlagClassifier.ClassificationResult;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.helper.StudentImportHelper.NameParts;
import com.ess.modules.student.service.helper.StudentImportHelper.ParsedFullRow;
import com.ess.modules.student.service.helper.StudentImportHelper.SimpleImportRow;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

@Slf4j
@Service
@RequiredArgsConstructor
public class StudentServiceImpl implements StudentService {
    // This exact C extension must serialize all enrollment mutations with final publication.
    // Field injection preserves legacy direct-constructor unit tests; production injection is required.
    @org.springframework.beans.factory.annotation.Autowired
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService sectionMutationGate;

    private void lockSectionMutation() {
        if (sectionMutationGate != null) sectionMutationGate.lockForMutation();
    }



    private static final String DEFAULT_SEMESTER_ID = "HK1-2026-2027";
    private static final String DEFAULT_COURSE_CLASS_CODE = "IMPORT";

    private final StudentRepository studentRepository;
    private final StudentEnrollmentRepository studentEnrollmentRepository;
    private final StudentRegistrationRepository registrationRepository;
    private final SubjectRepository subjectRepository;
    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;
    private final StudentImportHelper importHelper;
    private final StudentFlagClassifier flagClassifier;
    private final StudentMapper studentMapper;
    private final StudentAccountProvisioningService studentAccounts;

    @PersistenceContext
    private EntityManager entityManager;

    private ScheduleEditPolicy scheduleEditPolicy = new ScheduleEditPolicy();
    private SeatingRollCallService seatingRollCallService;
    private com.ess.modules.student.service.StudentScheduleCache studentScheduleCache;

    @Autowired(required = false)
    public void setScheduleEditPolicy(ScheduleEditPolicy scheduleEditPolicy) {
        if (scheduleEditPolicy != null) {
            this.scheduleEditPolicy = scheduleEditPolicy;
        }
    }

    @Autowired(required = false)
    public void setSeatingRollCallService(SeatingRollCallService seatingRollCallService) {
        this.seatingRollCallService = seatingRollCallService;
    }

    @Autowired(required = false)
    public void setStudentScheduleCache(com.ess.modules.student.service.StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    /** Immutable data-only plan, never a retained managed entity or mutable workbook handle. */
    private record FullRowValue(Integer stt, String studentCode, String fullName, String middleName, String firstName,
            String dateOfBirth, String gender, String className, String faculty, String subjectCode,
            String subjectName, String courseClassCode) {
        static FullRowValue from(StudentExcelRowDto row) {
            return new FullRowValue(row.getStt(), row.getStudentCode(), row.getFullName(), row.getMiddleName(),
                    row.getFirstName(), row.getDateOfBirthStr(), row.getGender(), row.getClassName(), row.getFaculty(),
                    row.getSubjectCode(), row.getSubjectName(), row.getCourseClassCode());
        }
        StudentExcelRowDto dto() {
            return StudentExcelRowDto.builder().stt(stt).studentCode(studentCode).fullName(fullName)
                    .middleName(middleName).firstName(firstName).dateOfBirthStr(dateOfBirth).gender(gender)
                    .className(className).faculty(faculty).subjectCode(subjectCode)
                    .subjectName(subjectName).courseClassCode(courseClassCode).build();
        }
    }

    private record FullImportPlan(List<FullRowValue> rows, WorkbookValidation validation) {
        FullImportPlan { rows=List.copyOf(rows); }
    }

    private record QuickImportPlan(List<SimpleImportRow> rows, WorkbookValidation validation,
            Long scheduleId, String semesterId) {
        QuickImportPlan { rows=List.copyOf(rows); }
    }

    @Override
    @Transactional(readOnly = true)
    public WorkbookValidation previewFullStudentExcel(MultipartFile file, String semesterId) {
        if (semesterId == null || semesterId.isBlank() || semesterId.trim().length() > 50)
            throw new BusinessException("Mã học kỳ không hợp lệ.");
        return prepareFullImport(file,semesterId.trim()).validation();
    }

    private FullImportPlan prepareFullImport(MultipartFile file, String semesterId) {
        var parsed=importHelper.parseFullWorkbook(file);
        Set<String> existingDbKeys = loadExistingEnrollmentKeys(semesterId);
        Set<String> fileEnrollmentKeys = new HashSet<>();
        List<ErrorDetail> errors = new ArrayList<>();
        List<FullRowValue> rows = new ArrayList<>();
        var conflicts=studentAccounts.conflictingStudentCodes(parsed.rows().stream().map(row -> row.dto().getStudentCode())
                .filter(code -> importHelper.findStudentCodeValidationError(code)==null).toList());
        for (ParsedFullRow row : parsed.rows()) {
            StudentExcelRowDto dto = row.dto();
            rows.add(FullRowValue.from(dto));
            boolean existsInDb = dto.getStudentCode() != null && !dto.getStudentCode().isBlank()
                    && dto.getSubjectCode() != null && !dto.getSubjectCode().isBlank()
                    && existingDbKeys.contains(buildDedupeKey(dto.getStudentCode(), dto.getSubjectCode()));
            importHelper.validateFullRow(dto, row.excelRowNumber(), semesterId, fileEnrollmentKeys, existsInDb, errors);
            addAccountConflict(errors, conflicts, row.excelRowNumber(), dto.getStudentCode());
        }
        return new FullImportPlan(rows,WorkbookValidation.from(rows.size(),parsed.columns(),errors));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public StudentImportResultResponse importStudentsFromExcel(MultipartFile file, String semesterId) {
        lockSectionMutation();
        studentAccounts.lockIdentifierNamespaceForImport();
        String activeSemesterId = (semesterId != null && !semesterId.isBlank())
                ? semesterId
                : resolveActiveSemesterId();
        var plan=prepareFullImport(file,activeSemesterId);
        var validation=plan.validation();
        if (!validation.clean()) {
            triggerRollbackIfActive();
            return StudentImportResultResponse.builder()
                    .totalRows(validation.totalRows()).importedRows(0).failedRows(validation.failedRows())
                    .errors(validation.errors()).build();
        }
        saveFullStudentsAndEnrollments(plan.rows().stream().map(FullRowValue::dto).toList(), activeSemesterId);
        return StudentImportResultResponse.builder().totalRows(validation.totalRows())
                .importedRows(validation.totalRows()).failedRows(0).errors(List.of()).build();
    }

    @Override
    @Transactional(readOnly = true)
    public StudentScopedPreview previewQuickStudentExcel(MultipartFile file) {
        var plan=prepareQuickImport(file, false, null, null);
        return new StudentScopedPreview(plan.validation(),plan.scheduleId(),plan.semesterId());
    }

    @Override
    @Transactional(readOnly = true)
    public WorkbookValidation previewQuickStudentExcel(MultipartFile file, Long expectedScheduleId, String expectedSemesterId) {
        return prepareQuickImport(file,true,expectedScheduleId,expectedSemesterId).validation();
    }

    private QuickImportPlan prepareQuickImport(MultipartFile file, boolean scoped, Long expectedScheduleId,
            String expectedSemesterId) {
        var parsed=importHelper.parseSimpleWorkbook(file);
        List<ErrorDetail> errors=importHelper.validateSimpleRows(parsed.rows());
        ExamSchedule selected = resolveActiveSchedule();
        com.ess.modules.solver.optimizer.SectionScheduleGuard.requireSupportedPolicy(selected);
        if (selected != null && selected.getPolicyVersion() >= 2) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không nhập nhanh vào lịch theo lớp học phần. Nhập theo kỳ, liên kết lớp và sinh lại lịch.");
        }
        Long scheduleId=selected == null ? null : selected.getId();
        String semesterId = semesterOf(selected);
        if (scoped && (!Objects.equals(expectedScheduleId,scheduleId) || !Objects.equals(expectedSemesterId,semesterId))) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),"Lịch hoặc học kỳ nhập nhanh đã thay đổi. Hãy tạo bản nháp mới.");
        }
        var conflicts=studentAccounts.conflictingStudentCodes(parsed.rows().stream().map(SimpleImportRow::studentCode)
                .filter(code -> importHelper.findStudentCodeValidationError(code)==null).toList());
        for (var row:parsed.rows()) addAccountConflict(errors,conflicts,row.rowNumber(),row.studentCode());
        return new QuickImportPlan(parsed.rows(),WorkbookValidation.from(parsed.rows().size(),parsed.columns(),errors),
                scheduleId,semesterId);
    }

    private void addAccountConflict(List<ErrorDetail> errors,Set<String> conflicts,int row,String code) {
        if(code != null && conflicts.contains(code.trim().toUpperCase(Locale.ROOT))) {
            errors.add(ErrorDetail.builder().row(row).entity("Student").field("studentCode").rejectedValue(code)
                    .reason("MSSV trùng tài khoản có vai trò khác.").build());
        }
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public int importStudentsFromExcel(MultipartFile file) {
        lockSectionMutation();
        studentAccounts.lockIdentifierNamespaceForImport();
        return applyQuickImport(prepareQuickImport(file,false,null,null));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public int importQuickStudentExcel(MultipartFile file, Long expectedScheduleId, String expectedSemesterId) {
        lockSectionMutation();
        studentAccounts.lockIdentifierNamespaceForImport();
        return applyQuickImport(prepareQuickImport(file,true,expectedScheduleId,expectedSemesterId));
    }

    private int applyQuickImport(QuickImportPlan plan) {
        if(!plan.validation().clean()) {
            var issue=plan.validation().issues().getFirst();
            throw new BusinessException("Dòng " + issue.row() + ": " + issue.reason());
        }
        List<SimpleImportRow> rows=plan.rows();
        String semesterId=plan.semesterId();
        Long scheduleId=plan.scheduleId();
        // This is the existing optional registration sync, not scheduling a new seat.
        // Use the same parent lock as edits/publication before seeing existing registrations.
        // Inspect the scalar locked state, not the entity already managed by the initial listing.
        boolean canSync = scheduleId != null
                && allowsImportSync(examScheduleRepository.lockAndFetchScheduleState(scheduleId));

        Map<String, Student> studentMap = resolveOrCreateStudentsForSimpleImport(rows);
        Map<String, Boolean> enrollmentEligibility = new HashMap<>();
        List<StudentEnrollment> existing = studentEnrollmentRepository.findBySemesterId(semesterId);
        if (existing != null) {
            for (StudentEnrollment enrollment : existing) {
                String key = buildDedupeKey(enrollment.getStudentCode(), enrollment.getSubjectCode());
                enrollmentEligibility.merge(key, Boolean.TRUE.equals(enrollment.getIsEligible()), (a, b) -> a && b);
            }
        }
        Map<String, Subject> subjectsByCode = loadSubjectsByCodes(rows.stream()
                .map(SimpleImportRow::subjectCode)
                .filter(Objects::nonNull)
                .filter(s -> !s.isBlank())
                .toList());
        Map<String, ExamSession> sessionBySubjectCode = new HashMap<>();
        Set<String> assigned = new HashSet<>();
        if (canSync) {
            examSessionRepository.findByExamScheduleId(scheduleId).stream()
                    .sorted(java.util.Comparator.comparing(ExamSession::getId))
                    .filter(session -> session.getSubject() != null)
                    .forEach(session -> {
                        String subjectKey = normalizedCode(session.getSubject().getSubjectCode());
                        if (subjectKey.isEmpty()) return;
                        sessionBySubjectCode.putIfAbsent(subjectKey, session);
                        if (session.getRegistrations() != null) {
                            for (StudentRegistration existingRegistration : session.getRegistrations()) {
                                assigned.add(buildDedupeKey(existingRegistration.getMssv(), subjectKey));
                            }
                        }
                    });
        }

        List<StudentEnrollment> enrollmentsToSave = new ArrayList<>();
        List<StudentRegistration> registrationsToSave = new ArrayList<>();

        for (SimpleImportRow row : rows) {
            Student student = studentMap.get(normalizedCode(row.studentCode()));
            String subjectCode = (row.subjectCode() != null && !row.subjectCode().isBlank())
                    ? row.subjectCode().trim()
                    : DEFAULT_COURSE_CLASS_CODE;

            Subject subject = subjectsByCode.get(subjectCode);
            String subjectName = subject != null ? subject.getSubjectName() : null;

            String enrollmentKey = buildDedupeKey(row.studentCode(), subjectCode);
            // A new simple import enrollment is eligible, but an existing row keeps its eligibility.
            if (enrollmentEligibility.putIfAbsent(enrollmentKey, true) == null) {
                StudentEnrollment enrollment = StudentEnrollment.builder()
                        .student(student)
                        .studentCode(student.getStudentCode())
                        .subjectCode(subjectCode)
                        .subjectName(subjectName)
                        .courseClassCode(DEFAULT_COURSE_CLASS_CODE)
                        .semesterId(semesterId)
                        .enrollmentType(EnrollmentType.REGULAR)
                        .isEligible(true)
                        .build();
                ClassificationResult classified = flagClassifier.classifyEnrollment(enrollment);
                enrollment.setEnrollmentType(classified.enrollmentType());
                enrollment.setFlagReason(classified.flagReason());
                enrollmentsToSave.add(enrollment);
            }

            ExamSession matchingSession = sessionBySubjectCode.get(normalizedCode(subjectCode));
            if (matchingSession != null && enrollmentEligibility.get(enrollmentKey) && assigned.add(enrollmentKey)) {
                registrationsToSave.add(StudentRegistration.builder()
                        .mssv(student.getStudentCode())
                        .fullName(student.getFullName())
                        .classGroup(student.getClassName())
                        .faculty(student.getFaculty())
                        .examSession(matchingSession)
                        .build());
            }
        }

        if (!enrollmentsToSave.isEmpty()) {
            studentEnrollmentRepository.saveAll(enrollmentsToSave);
        }
        if (!registrationsToSave.isEmpty()) {
            registrationRepository.saveAll(registrationsToSave);
        }
        studentAccounts.provision(studentMap.values());

        log.info("Đã nạp và lưu DB thành công {} bản ghi sinh viên cho học kỳ {}", rows.size(), semesterId);
        return rows.size();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentDTO> getRegistrationsByMssv(String mssv) {
        List<StudentDTO> regDtos = registrationRepository.findByMssv(mssv).stream()
                .map(studentMapper::toStudentDTO)
                .toList();
        List<StudentDTO> enrollmentDtos = studentEnrollmentRepository.findByStudentCode(mssv).stream()
                .map(studentMapper::toStudentDTO)
                .toList();
        return mergeAndClassify(regDtos, enrollmentDtos);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentDTO> getAllRegistrations() {
        List<StudentDTO> regDtos = registrationRepository.findAll().stream()
                .map(studentMapper::toStudentDTO)
                .toList();
        List<StudentDTO> enrollmentDtos = studentEnrollmentRepository.findAll().stream()
                .map(studentMapper::toStudentDTO)
                .toList();
        return mergeAndClassify(regDtos, enrollmentDtos);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<StudentDTO> getManagementPage(String keyword, String semesterId, EnrollmentType type,
                                              Pageable pageable) {
        List<StudentDTO> merged = managementRegistrations();
        // Classification depends on the full merged population, not on the selected filters or page.
        String needle = normalizeManagementText(keyword);
        String term = StringUtils.hasText(semesterId) ? normalizeManagementText(semesterId) : null;
        long offset = pageable.getOffset();
        List<StudentDTO> pageRows = new ArrayList<>();
        long total = 0;
        for (StudentDTO row : merged) {
            if ((term != null && !term.equals(normalizeManagementText(row.getSemesterId())))
                    || (type != null && type != row.getEnrollmentType())
                    || !matchesManagementKeyword(row, needle)) {
                continue;
            }
            if (total >= offset && pageRows.size() < pageable.getPageSize()) {
                // The list still needs source and IDs for authorized edit links.
                if (StudentExamScheduleVisibility.isHiddenStatus(row.getScheduleStatus())) {
                    row.setSbd(null);
                    row.setSeatNumber(0);
                }
                pageRows.add(row);
            }
            total++;
        }
        return new PageImpl<>(pageRows, pageable, total);
    }

    private List<StudentDTO> managementRegistrations() {
        var cache = studentMapper.newManagementMappingCache();
        List<StudentDTO> registrations = registrationRepository.findManagementRows().stream()
                .map(row -> studentMapper.toManagementRegistrationDTO(row, cache)).toList();
        List<StudentDTO> enrollments = studentEnrollmentRepository.findManagementRows().stream()
                .map(row -> studentMapper.toManagementEnrollmentDTO(row, cache)).toList();
        return mergeAndClassify(registrations, enrollments, true);
    }

    private static boolean matchesManagementKeyword(StudentDTO row, String needle) {
        return needle.isEmpty() || normalizeManagementText(row.getMssv()).contains(needle)
                || normalizeManagementText(row.getFullName()).contains(needle)
                || normalizeManagementText(row.getClassGroup()).contains(needle)
                || normalizeManagementText(row.getSubjectCode()).contains(needle)
                || normalizeManagementText(row.getSubjectName()).contains(needle)
                || normalizeManagementText(row.getFaculty()).contains(needle);
    }

    private static String normalizeManagementText(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StudentDTO updateRegistration(Long id, UpdateStudentRegistrationRequest request) {
        lockSectionMutation();
        String mssv = request.getMssv().trim();
        String fullName = request.getFullName().trim();
        String classGroup = trimToNull(request.getClassGroup());
        String major = trimToNull(request.getMajor());
        String subjectCode = trimToNull(request.getSubjectCode());
        String requestedSbd = trimToNull(request.getSbd());
        Integer requestedSeatNumber = request.getSeatNumber();
        String note = trimToNull(request.getNote());
        String requestedSource = trimToNull(request.getSource());
        String requestedSemesterId = trimToNull(request.getSemesterId());

        boolean explicitEnrollmentOnly = "ENROLLMENT".equalsIgnoreCase(requestedSource)
                && request.getRegistrationId() == null;

        StudentRegistration targetReg = null;
        if (!explicitEnrollmentOnly) {
            Long targetRegId = request.getRegistrationId() != null ? request.getRegistrationId() : id;
            targetReg = registrationRepository.findById(targetRegId)
                    .filter(reg -> reg.getMssv() != null && reg.getMssv().equalsIgnoreCase(mssv))
                    .filter(reg -> matchesScheduleScope(reg, request.getScheduleId(), requestedSemesterId))
                    .orElse(null);
            if ("REGISTRATION".equalsIgnoreCase(requestedSource) && targetReg == null) {
                throw new ResourceNotFoundException("Không tìm thấy bản ghi đăng ký thi với ID: " + targetRegId);
            }
        }

        StudentRegistration updatedReg = null;
        String effectiveSemesterId = requestedSemesterId;
        String effectiveSubjectCode = subjectCode;
        if (targetReg != null) {
            ExamSession session = targetReg.getExamSession();
            ExamSchedule parentSchedule = session != null ? session.getExamSchedule() : null;
            if (parentSchedule != null) {
                Long scheduleId = parentSchedule.getId();
                Long originalSessionId = session.getId();
                var lockedParent = examScheduleRepository.lockPublicationState(scheduleId)
                        .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId));
                com.ess.modules.solver.optimizer.SectionScheduleGuard.requireSupportedPolicy(parentSchedule);
                Number lockedFlag = lockedParent.getLockedFlag();
                scheduleEditPolicy.requireEditable(
                        lockedParent.getStatus(),
                        lockedFlag == null || lockedFlag.intValue() != 0,
                        HttpStatus.CONFLICT.value(),
                        "Lịch thi không ở trạng thái bản nháp (DRAFT) hoặc đã khóa, không thể chỉnh sửa thông tin dự thi, SBD hoặc số ghế."
                );
                // The first entity read only locates the lock. Under repeatable read, findById
                // would reuse that cached/snapshot state even if a seating writer just committed.
                // Refresh the registration using a current locking read after the parent lock.
                try {
                    entityManager.refresh(targetReg, LockModeType.PESSIMISTIC_WRITE);
                } catch (EntityNotFoundException ex) {
                    throw new ResourceNotFoundException("Không tìm thấy bản ghi đăng ký thi với ID: " + targetReg.getId());
                }
                session = targetReg.getExamSession();
                String lockedTerm = trimToNull(lockedParent.getAcademicTerm());
                if (session == null || !Objects.equals(originalSessionId, session.getId())
                        || session.getExamSchedule() == null
                        || !Objects.equals(scheduleId, session.getExamSchedule().getId())
                        || !mssv.equalsIgnoreCase(targetReg.getMssv())
                        || (effectiveSemesterId != null && !effectiveSemesterId.equalsIgnoreCase(lockedTerm))) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Phạm vi đăng ký thi đã thay đổi. Vui lòng tải lại trước khi chỉnh sửa.");
                }
                if (effectiveSemesterId == null) {
                    effectiveSemesterId = lockedTerm;
                }
            }
            if (effectiveSubjectCode == null && session != null && session.getSubject() != null) {
                effectiveSubjectCode = trimToNull(session.getSubject().getSubjectCode());
            }

            targetReg.setFullName(fullName);
            targetReg.setClassGroup(classGroup);
            targetReg.setMajor(major);

            if (seatingRollCallService != null) {
                seatingRollCallService.syncStudentRegistrationAssignment(targetReg, requestedSbd, requestedSeatNumber);
                updatedReg = targetReg;
            } else {
                if (requestedSbd != null) {
                    targetReg.setSbd(requestedSbd);
                }
                if (requestedSeatNumber != null && requestedSeatNumber > 0) {
                    targetReg.setSeatNumber(requestedSeatNumber);
                }
                updatedReg = registrationRepository.save(targetReg);
                if (studentScheduleCache != null) {
                    studentScheduleCache.evictAfterCommit();
                }
            }
        }

        StudentEnrollment matchingEnrollment = resolveMatchingEnrollment(
                updatedReg != null ? request.getEnrollmentId() : (request.getEnrollmentId() != null ? request.getEnrollmentId() : id),
                mssv,
                effectiveSubjectCode,
                effectiveSemesterId,
                updatedReg != null
        );
        if (updatedReg == null && matchingEnrollment == null) {
            throw new ResourceNotFoundException("Không tìm thấy thông tin sinh viên dự thi với ID: " + id);
        }

        studentRepository.findByStudentCode(mssv).ifPresent(student -> {
            NameParts parts = importHelper.splitVietnameseName(fullName);
            student.setFullName(parts.fullName());
            student.setMiddleName(parts.middleName());
            student.setFirstName(parts.firstName());
            if (classGroup != null) {
                student.setClassName(classGroup);
            }
            studentRepository.save(student);
        });

        StudentEnrollment updatedEnrollment = null;
        if (matchingEnrollment != null) {
            if (request.getEnrollmentType() != null) {
                matchingEnrollment.setEnrollmentType(request.getEnrollmentType());
                matchingEnrollment.setIsManuallyOverridden(true);
            }
            if (request.getNote() != null) {
                matchingEnrollment.setFlagReason(note);
            }
            updatedEnrollment = studentEnrollmentRepository.save(matchingEnrollment);
        }

        if (updatedReg != null) {
            StudentDTO dto = studentMapper.toStudentDTO(updatedReg);
            if (updatedEnrollment != null) {
                dto.setEnrollmentId(updatedEnrollment.getId());
                if (dto.getSemesterId() == null) {
                    dto.setSemesterId(updatedEnrollment.getSemesterId());
                }
            }
            EnrollmentType effectiveType = updatedEnrollment != null
                    ? updatedEnrollment.getEnrollmentType()
                    : request.getEnrollmentType();
            if (effectiveType != null) {
                applyEnrollmentFlags(dto, effectiveType);
            }
            if (updatedEnrollment != null) {
                dto.setNote(updatedEnrollment.getFlagReason());
            } else if (note != null) {
                dto.setNote(note);
            }
            return dto;
        }

        StudentDTO dto = studentMapper.toStudentDTO(updatedEnrollment);
        dto.setFullName(fullName);
        if (classGroup != null) {
            dto.setClassGroup(classGroup);
        }
        if (major != null) {
            dto.setMajor(major);
        }
        return dto;
    }

    private boolean matchesScheduleScope(StudentRegistration reg, Long requestedScheduleId, String requestedSemesterId) {
        if (requestedScheduleId == null && requestedSemesterId == null) {
            return true;
        }
        ExamSchedule schedule = reg.getExamSession() != null ? reg.getExamSession().getExamSchedule() : null;
        if (requestedScheduleId != null) {
            if (schedule == null || !Objects.equals(schedule.getId(), requestedScheduleId)) {
                return false;
            }
        }
        if (requestedSemesterId != null && schedule != null && schedule.getAcademicTerm() != null) {
            return requestedSemesterId.equalsIgnoreCase(schedule.getAcademicTerm().trim());
        }
        return true;
    }

    private StudentEnrollment resolveMatchingEnrollment(
            Long enrollmentId,
            String mssv,
            String subjectCode,
            String semesterId,
            boolean isRegistrationUpdate
    ) {
        if (enrollmentId != null) {
            StudentEnrollment byId = studentEnrollmentRepository.findById(enrollmentId)
                    .filter(e -> e.getStudentCode() != null && e.getStudentCode().equalsIgnoreCase(mssv))
                    .filter(e -> subjectCode == null || subjectCode.equalsIgnoreCase(e.getSubjectCode()))
                    .filter(e -> semesterId == null || e.getSemesterId() == null || semesterId.equalsIgnoreCase(e.getSemesterId()))
                    .orElse(null);
            if (byId != null) {
                return byId;
            }
            if (!isRegistrationUpdate) {
                // Nếu chỉ định rõ enrollmentId/id cho enrollment mà không khớp phạm vi thì không tự nhảy sang kỳ khác
                return null;
            }
        }

        List<StudentEnrollment> byCode = studentEnrollmentRepository.findByStudentCode(mssv);
        if (byCode == null || byCode.isEmpty()) {
            return null;
        }

        List<StudentEnrollment> candidates = byCode.stream()
                .filter(e -> subjectCode == null || subjectCode.equalsIgnoreCase(e.getSubjectCode()))
                .filter(e -> semesterId == null || (e.getSemesterId() != null && semesterId.equalsIgnoreCase(e.getSemesterId())))
                .toList();

        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        if (candidates.size() > 1) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Phạm vi bản ghi đăng ký học phần không duy nhất cho MSSV " + mssv
                            + ". Vui lòng chỉ định rõ học kỳ hoặc mã bản ghi enrollment.");
        }
        return null;
    }

    private void applyEnrollmentFlags(StudentDTO dto, EnrollmentType type) {
        dto.setEnrollmentType(type);
        dto.setRetake(type == EnrollmentType.RETAKE);
        dto.setAccelerated(type == EnrollmentType.ADVANCED);
        dto.setCrossEnrolled(type == EnrollmentType.COMPOSITE);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public List<StudentDTO> flagRetakeAndAcceleratedStudents(List<StudentDTO> studentList) {
        return classifyRegistrations(studentList, false);
    }

    private List<StudentDTO> classifyRegistrations(List<StudentDTO> studentList, boolean management) {
        if (studentList == null || studentList.isEmpty()) {
            return studentList;
        }
        List<String> subjectCodes = studentList.stream()
                .map(StudentDTO::getSubjectCode)
                .filter(Objects::nonNull)
                .filter(s -> !s.isBlank())
                .toList();
        if (management) {
            return flagClassifier.classifyManagementStudentDTOsWithGeneralFlags(
                    studentList, loadManagementGeneralFlags(subjectCodes));
        }
        return flagClassifier.classifyStudentDTOs(studentList, loadSubjectsByCodes(subjectCodes));
    }

    private List<StudentDTO> mergeAndClassify(List<StudentDTO> regDtos, List<StudentDTO> enrollmentDtos) {
        return mergeAndClassify(regDtos, enrollmentDtos, false);
    }

    private List<StudentDTO> mergeAndClassify(List<StudentDTO> regDtos, List<StudentDTO> enrollmentDtos,
                                               boolean management) {
        if (enrollmentDtos.isEmpty()) {
            return classifyRegistrations(new ArrayList<>(regDtos), management);
        }

        EnrollmentIndex enrollmentsByScopedKey = new EnrollmentIndex(management);
        // The management path never consults the base index if every registration has a term.
        boolean needsBaseIndex = !management || regDtos.stream().anyMatch(reg ->
                reg.getSemesterId() == null || reg.getSemesterId().isBlank());
        EnrollmentIndex enrollmentsByBaseKey = needsBaseIndex ? new EnrollmentIndex(management) : null;
        for (StudentDTO enrollmentDto : enrollmentDtos) {
            String scopedKey = buildScopedEnrollmentKey(
                    enrollmentDto.getMssv(), enrollmentDto.getSubjectCode(), enrollmentDto.getSemesterId());
            enrollmentsByScopedKey.add(scopedKey, enrollmentDto);
            if (enrollmentsByBaseKey != null) {
                String baseKey = buildDedupeKey(enrollmentDto.getMssv(), enrollmentDto.getSubjectCode());
                enrollmentsByBaseKey.add(baseKey, enrollmentDto);
            }
        }

        Set<Long> matchedEnrollmentIds = new HashSet<>();
        List<StudentDTO> result = new ArrayList<>();

        for (StudentDTO regDto : regDtos) {
            StudentDTO matchedEnrollment = null;
            if (regDto.getSemesterId() != null && !regDto.getSemesterId().isBlank()) {
                String scopedKey = buildScopedEnrollmentKey(
                        regDto.getMssv(), regDto.getSubjectCode(), regDto.getSemesterId());
                matchedEnrollment = enrollmentsByScopedKey.unique(scopedKey);
            } else {
                String baseKey = buildDedupeKey(regDto.getMssv(), regDto.getSubjectCode());
                matchedEnrollment = enrollmentsByBaseKey.unique(baseKey);
            }

            if (matchedEnrollment != null) {
                regDto.setEnrollmentId(matchedEnrollment.getEnrollmentId() != null
                        ? matchedEnrollment.getEnrollmentId()
                        : matchedEnrollment.getId());
                if (regDto.getSemesterId() == null) {
                    regDto.setSemesterId(matchedEnrollment.getSemesterId());
                }
                regDto.setEnrollmentType(matchedEnrollment.getEnrollmentType());
                regDto.setRetake(matchedEnrollment.isRetake());
                regDto.setAccelerated(matchedEnrollment.isAccelerated());
                regDto.setCrossEnrolled(matchedEnrollment.isCrossEnrolled());
                if (regDto.getNote() == null) {
                    regDto.setNote(matchedEnrollment.getNote());
                }
                Long eid = regDto.getEnrollmentId();
                if (eid != null) {
                    matchedEnrollmentIds.add(eid);
                }
            }
            result.add(regDto);
        }

        for (StudentDTO enrollmentDto : enrollmentDtos) {
            Long eid = enrollmentDto.getEnrollmentId() != null ? enrollmentDto.getEnrollmentId() : enrollmentDto.getId();
            if (eid == null || !matchedEnrollmentIds.contains(eid)) {
                result.add(enrollmentDto);
            }
        }

        return classifyRegistrations(result, management);
    }

    /**
     * Only uniqueness matters for a lookup. The compact management index stores a null value
     * for an ambiguous key, which must stay ambiguous even after a third matching enrollment.
     * The legacy index retains its existing list-based behavior for other callers.
     */
    private static final class EnrollmentIndex {
        private final Map<String, StudentDTO> compact;
        private final Map<String, List<StudentDTO>> legacy;

        private EnrollmentIndex(boolean management) {
            compact = management ? new HashMap<>() : null;
            legacy = management ? null : new LinkedHashMap<>();
        }

        void add(String key, StudentDTO enrollment) {
            if (compact != null) {
                if (compact.containsKey(key)) {
                    compact.put(key, null);
                } else {
                    compact.put(key, enrollment);
                }
            } else {
                legacy.computeIfAbsent(key, ignored -> new ArrayList<>()).add(enrollment);
            }
        }

        StudentDTO unique(String key) {
            if (compact != null) {
                return compact.get(key);
            }
            List<StudentDTO> matches = legacy.get(key);
            return matches != null && matches.size() == 1 ? matches.get(0) : null;
        }
    }

    private String buildScopedEnrollmentKey(String mssv, String subjectCode, String semesterId) {
        String normalizedTerm = semesterId == null ? "" : semesterId.trim().toUpperCase(Locale.ROOT);
        return buildDedupeKey(mssv, subjectCode) + "|" + normalizedTerm;
    }

    private Set<String> loadExistingEnrollmentKeys(String semesterId) {
        Set<String> keys = new HashSet<>();
        List<StudentEnrollment> existing = studentEnrollmentRepository.findBySemesterId(semesterId);
        if (existing != null) {
            for (StudentEnrollment enrollment : existing) {
                keys.add(buildDedupeKey(enrollment.getStudentCode(), enrollment.getSubjectCode()));
            }
        }
        return keys;
    }

    private String buildDedupeKey(String mssv, String subjectCode) {
        String code = mssv != null ? mssv.trim().toUpperCase(Locale.ROOT) : "";
        String sub = subjectCode != null ? subjectCode.trim().toUpperCase(Locale.ROOT) : "";
        return code + "_" + sub;
    }

    private String normalizedCode(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private void saveFullStudentsAndEnrollments(List<StudentExcelRowDto> rowDtos, String semesterId) {
        List<String> distinctCodes = rowDtos.stream()
                .map(dto -> dto.getStudentCode().trim())
                .distinct()
                .toList();

        Map<String, Student> studentMap = new HashMap<>();
        List<Student> existingStudents = studentRepository.findByStudentCodeIn(distinctCodes);
        if (existingStudents != null) {
            for (Student existing : existingStudents) {
                studentMap.put(normalizedCode(existing.getStudentCode()), existing);
            }
        }

        List<Student> newStudentsToSave = new ArrayList<>();
        for (StudentExcelRowDto dto : rowDtos) {
            String code = normalizedCode(dto.getStudentCode());
            if (!studentMap.containsKey(code)) {
                Student newStudent = importHelper.buildStudentEntity(dto);
                studentMap.put(code, newStudent);
                newStudentsToSave.add(newStudent);
            }
        }

        if (!newStudentsToSave.isEmpty()) {
            studentRepository.saveAll(newStudentsToSave);
        }

        List<StudentEnrollment> enrollments = new ArrayList<>(rowDtos.size());
        for (StudentExcelRowDto dto : rowDtos) {
            Student student = studentMap.get(normalizedCode(dto.getStudentCode()));
            StudentEnrollment enrollment = StudentEnrollment.builder()
                    .student(student)
                    .studentCode(student.getStudentCode())
                    .subjectCode(dto.getSubjectCode().trim())
                    .subjectName(dto.getSubjectName() != null ? dto.getSubjectName().trim() : null)
                    .courseClassCode(dto.getCourseClassCode().trim())
                    .semesterId(semesterId)
                    .enrollmentType(EnrollmentType.REGULAR)
                    .isEligible(true)
                    .build();

            ClassificationResult classified = flagClassifier.classifyEnrollment(enrollment);
            enrollment.setEnrollmentType(classified.enrollmentType());
            enrollment.setFlagReason(classified.flagReason());
            enrollments.add(enrollment);
        }

        studentEnrollmentRepository.saveAll(enrollments);
        studentAccounts.provision(studentMap.values());
    }

    private Map<String, Student> resolveOrCreateStudentsForSimpleImport(List<SimpleImportRow> rows) {
        List<String> distinctCodes = rows.stream()
                .map(SimpleImportRow::studentCode)
                .distinct()
                .toList();

        Map<String, Student> studentMap = new HashMap<>();
        List<Student> existingStudents = studentRepository.findByStudentCodeIn(distinctCodes);
        if (existingStudents != null) {
            for (Student existing : existingStudents) {
                studentMap.put(normalizedCode(existing.getStudentCode()), existing);
            }
        }

        List<Student> newStudents = new ArrayList<>();
        for (SimpleImportRow row : rows) {
            String code = normalizedCode(row.studentCode());
            if (!studentMap.containsKey(code)) {
                NameParts parts = importHelper.splitVietnameseName(row.fullName());
                Student created = Student.builder()
                        .studentCode(row.studentCode())
                        .fullName(parts.fullName())
                        .middleName(parts.middleName())
                        .firstName(parts.firstName())
                        .cohortYear(importHelper.extractCohortYear(code, null))
                        .build();
                studentMap.put(code, created);
                newStudents.add(created);
            }
        }

        if (!newStudents.isEmpty()) {
            studentRepository.saveAll(newStudents);
        }
        return studentMap;
    }

    private String resolveActiveSemesterId() {
        return semesterOf(resolveActiveSchedule());
    }

    private ExamSchedule resolveActiveSchedule() {
        List<ExamSchedule> schedules = examScheduleRepository.findAll();
        if (schedules == null || schedules.isEmpty()) return null;
        // The latest persisted schedule determines the existing default term; query order is not guaranteed.
        return schedules.stream().max(java.util.Comparator.comparing(ExamSchedule::getId,
                java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()))).orElse(null);
    }

    private String semesterOf(ExamSchedule schedule) {
        String term = schedule == null ? null : schedule.getAcademicTerm();
        return term == null || term.isBlank() ? DEFAULT_SEMESTER_ID : term.trim();
    }

    private boolean allowsImportSync(List<Object[]> lockedRows) {
        if (lockedRows == null || lockedRows.size() != 1 || lockedRows.getFirst() == null
                || lockedRows.getFirst().length < 2) return false;
        Object[] row = lockedRows.getFirst();
        String status = Objects.toString(row[0], "");
        Object state = row[1];
        boolean unlocked = Boolean.FALSE.equals(state)
                || (state instanceof Number number && number.intValue() == 0)
                || (state instanceof byte[] bytes && bytes.length == 1 && bytes[0] == 0)
                || (state instanceof String text && ("0".equals(text) || "false".equalsIgnoreCase(text)));
        return unlocked && ("DRAFT".equalsIgnoreCase(status) || "ADJUSTED".equalsIgnoreCase(status));
    }

    private static final int MANAGEMENT_SUBJECT_LOOKUP_BATCH = 200;

    /** Management requests need only the general flag, not managed Subject entities.
     * Each UNION branch retains the same DB equality predicate as the legacy lookup.
     * The ordinal maps results back to the exact raw key, including collation aliases.
     */
    private Map<String, Boolean> loadManagementGeneralFlags(List<String> subjectCodes) {
        List<String> keys = new ArrayList<>(new LinkedHashSet<>(subjectCodes));
        Map<String, Boolean> flags = new HashMap<>();
        for (int offset = 0; offset < keys.size(); offset += MANAGEMENT_SUBJECT_LOOKUP_BATCH) {
            int count = Math.min(MANAGEMENT_SUBJECT_LOOKUP_BATCH, keys.size() - offset);
            StringJoiner sql = new StringJoiner(" UNION ALL ");
            for (int i = 0; i < count; i++) {
                sql.add("SELECT " + i + " AS lookup_ordinal,s.id,s.is_general FROM subjects s WHERE s.subject_code = ?" + (i + 1));
            }
            Query query = entityManager.createNativeQuery(sql.toString());
            for (int i = 0; i < count; i++) {
                query.setParameter(i + 1, keys.get(offset + i));
            }
            boolean[] seen = new boolean[count];
            for (Object item : query.getResultList()) {
                if (!(item instanceof Object[] row) || row.length != 3 || !(row[1] instanceof Number id)) {
                    throw new IllegalStateException("Invalid management subject lookup row");
                }
                try {
                    if (new BigDecimal(id.toString()).longValueExact() <= 0) {
                        throw new IllegalStateException("Invalid management subject identity");
                    }
                } catch (NumberFormatException | ArithmeticException ex) {
                    throw new IllegalStateException("Invalid management subject identity", ex);
                }
                int ordinal = exactLookupInteger(row[0]);
                if (ordinal < 0 || ordinal >= count || seen[ordinal]) {
                    throw new IllegalStateException("Invalid or duplicate management subject lookup ordinal");
                }
                seen[ordinal] = true;
                flags.put(keys.get(offset + ordinal), decodeManagementGeneralFlag(row[2]));
            }
        }
        return flags;
    }

    private static int exactLookupInteger(Object value) {
        if (!(value instanceof Number number)) {
            throw new IllegalStateException("Invalid management subject lookup number");
        }
        try {
            return new BigDecimal(number.toString()).intValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new IllegalStateException("Invalid management subject lookup integer", ex);
        }
    }

    private static boolean decodeManagementGeneralFlag(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        int number;
        if (value instanceof byte[] bytes && bytes.length == 1) {
            number = bytes[0];
        } else {
            number = exactLookupInteger(value);
        }
        if (number != 0 && number != 1) {
            throw new IllegalStateException("Invalid management subject general flag");
        }
        return number == 1;
    }

    private Map<String, Subject> loadSubjectsByCodes(List<String> subjectCodes) {
        Map<String, Subject> result = new HashMap<>();
        if (subjectCodes == null || subjectCodes.isEmpty()) {
            return result;
        }
        for (String code : new HashSet<>(subjectCodes)) {
            subjectRepository.findBySubjectCode(code).ifPresent(subject -> result.put(code, subject));
        }
        return result;
    }

    private void triggerRollbackIfActive() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (NoTransactionException ignored) {
        }
    }
}
