package com.ess.modules.room.service;

import com.ess.common.enums.RoomType;
import com.ess.common.util.CampusCatalogPolicy;
import com.ess.common.util.ExamDurationPolicy;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.dto.DataScanIssueDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class InlineEditServiceImpl implements InlineEditService {

    @Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private static final int MAX_ROOM_CAPACITY = 500;
    private static final int MAX_DUTY_SLOTS = 30;
    private static final Set<String> VALID_ROOM_TYPES = Set.of(
            "STANDARD", "THEORY", "LAB", "COMPUTER_ROOM", "COMPUTER_LAB", "AUDITORIUM", "DRAWING", "SPECIAL");

    private final RoomRepository roomRepository;
    private final SubjectRepository subjectRepository;
    private final StudentRepository studentRepository;
    private final InvigilatorRepository invigilatorRepository;
    private DataValidationScannerService dataValidationScannerService;
    private AuditLogService auditLogService;

    public InlineEditServiceImpl(
            RoomRepository roomRepository,
            SubjectRepository subjectRepository,
            StudentRepository studentRepository,
            InvigilatorRepository invigilatorRepository) {
        this.roomRepository = roomRepository;
        this.subjectRepository = subjectRepository;
        this.studentRepository = studentRepository;
        this.invigilatorRepository = invigilatorRepository;
    }

    @Autowired(required = false)
    public void setDataValidationScannerService(DataValidationScannerService dataValidationScannerService) {
        this.dataValidationScannerService = dataValidationScannerService;
    }

    @Autowired(required = false)
    public void setAuditLogService(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @Override
    @Transactional(readOnly = true)
    public DataScanReportDTO scanMasterData() {
        List<DataScanIssueDTO> issues = new ArrayList<>();
        int roomErrors = scanRooms(issues);
        int studentErrors = scanStudents(issues);
        int subjectErrors = scanSubjects(issues);
        int invigilatorErrors = scanInvigilators(issues);

        int totalErrors = roomErrors + studentErrors + subjectErrors + invigilatorErrors;
        return DataScanReportDTO.builder()
                .totalErrors(totalErrors)
                .roomErrors(roomErrors)
                .studentErrors(studentErrors)
                .subjectErrors(subjectErrors)
                .invigilatorErrors(invigilatorErrors)
                .canConfirmClean(totalErrors == 0)
                .issues(issues)
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public InlineEditResultDTO applyInlineEdit(InlineEditDTO payload) {
        if (payload == null || payload.getEntityType() == null || payload.getEntityId() == null
                || payload.getFieldName() == null || payload.getFieldName().isBlank()) {
            throw new BusinessException("Thiếu thông tin entityType, entityId hoặc fieldName để sửa trực tiếp");
        }

        String entityType = payload.getEntityType().trim().toUpperCase(Locale.ROOT);
        String fieldName = payload.getFieldName().trim();

        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
        return switch (entityType) {
            case "ROOM" -> editRoom(payload.getEntityId(), fieldName, payload.getNewValue());
            case "SUBJECT" -> editSubject(payload.getEntityId(), fieldName, payload.getNewValue());
            case "STUDENT" -> editStudent(payload.getEntityId(), fieldName, payload.getNewValue());
            case "INVIGILATOR" -> editInvigilator(payload.getEntityId(), fieldName, payload.getNewValue());
            default -> throw new BusinessException("Loại dữ liệu không được hỗ trợ cho inline edit: " + entityType);
        };
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConfirmCleanResponseDTO confirmClean() {
        DataScanReportDTO report = scanMasterData();
        if (report.getTotalErrors() > 0) {
            throw new BusinessException(
                    "Không thể xác nhận chuẩn hóa vì vẫn còn " + report.getTotalErrors()
                            + " lỗi dữ liệu cần xử lý");
        }
        if (dataValidationScannerService != null) {
            ValidationReportDTO deepReport = dataValidationScannerService.validateAll();
            if (deepReport != null && deepReport.getTotalErrors() > 0) {
                throw new BusinessException(
                        "Không thể xác nhận chuẩn hóa vì kiểm tra toàn vẹn sâu còn "
                                + deepReport.getTotalErrors() + " lỗi cần xử lý");
            }
        }

        int totalChecked = (int) (roomRepository.count()
                + studentRepository.count()
                + subjectRepository.count()
                + invigilatorRepository.count());
        LocalDateTime confirmedAt = LocalDateTime.now();

        if (auditLogService != null) {
            auditLogService.recordDiffAudit(
                    "CONFIRM_MASTER_DATA_CLEAN",
                    "MasterData",
                    null,
                    Map.of(
                            "confirmed", true,
                            "totalCheckedRecords", totalChecked,
                            "confirmedAt", confirmedAt.toString()));
        }

        return ConfirmCleanResponseDTO.builder()
                .confirmed(true)
                .totalCheckedRecords(totalChecked)
                .confirmedAt(confirmedAt)
                .message("Đã xác nhận chuẩn hóa dữ liệu sạch thành công (" + totalChecked + " bản ghi hợp lệ)")
                .build();
    }

    private InlineEditResultDTO editRoom(Long id, String fieldName, Object rawValue) {
        Room room = roomRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phòng thi với ID: " + id));

        switch (fieldName) {
            case "capacity" -> {
                Integer capacity = parseInteger(rawValue);
                if (capacity == null || capacity <= 0) {
                    return invalidResult("ROOM", id, fieldName, rawValue,
                            "Sức chứa phòng thi phải là số nguyên lớn hơn 0");
                }
                if (capacity > MAX_ROOM_CAPACITY) {
                    return invalidResult("ROOM", id, fieldName, rawValue,
                            "Sức chứa phòng thi vượt quá giới hạn tối đa (" + MAX_ROOM_CAPACITY + " chỗ)");
                }
                room.setCapacity(capacity);
            }
            case "roomCode" -> {
                String code = normalizeString(rawValue);
                if (code.isEmpty() || code.length() > 50) {
                    return invalidResult("ROOM", id, fieldName, rawValue,
                            "Mã phòng thi không được để trống và tối đa 50 ký tự");
                }
                boolean duplicate = roomRepository.findByRoomCode(code)
                        .filter(existing -> !existing.getId().equals(id))
                        .isPresent();
                if (duplicate) {
                    return invalidResult("ROOM", id, fieldName, rawValue,
                            "Mã phòng thi '" + code + "' đã tồn tại");
                }
                room.setRoomCode(code);
            }
            case "floor" -> {
                Integer floor = parseInteger(rawValue);
                if (floor == null || floor < 1) {
                    return invalidResult("ROOM", id, fieldName, rawValue, "Tầng phải là số nguyên >= 1");
                }
                room.setFloor(floor);
            }
            case "roomType" -> {
                String type = normalizeString(rawValue).toUpperCase(Locale.ROOT);
                if (!RoomType.isCanonical(type)) {
                    return invalidResult("ROOM", id, fieldName, rawValue,
                            "Loại phòng không hợp lệ (STANDARD, LAB, COMPUTER_ROOM, AUDITORIUM, DRAWING)");
                }
                if (!CampusCatalogPolicy.validRoomTypeChange(room.getRoomType(), type)) {
                    return invalidResult("ROOM", id, fieldName, rawValue, CampusCatalogPolicy.ROOM_TYPE_ERROR);
                }
                room.setRoomType(type);
            }
            default -> throw new BusinessException("Trường '" + fieldName + "' không hỗ trợ sửa trực tiếp cho ROOM");
        }

        roomRepository.save(room);
        int remaining = scanMasterData().getTotalErrors();
        return InlineEditResultDTO.builder()
                .entityType("ROOM")
                .entityId(id)
                .fieldName(fieldName)
                .newValue(rawValue)
                .valid(true)
                .message("Đã cập nhật và kiểm tra hợp lệ dữ liệu phòng thi")
                .remainingErrors(remaining)
                .build();
    }

    private InlineEditResultDTO editSubject(Long id, String fieldName, Object rawValue) {
        Subject subject = subjectRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy môn học với ID: " + id));

        switch (fieldName) {
            case "subjectCode" -> {
                String code = normalizeString(rawValue);
                if (code.isEmpty() || code.length() > 50) {
                    return invalidResult("SUBJECT", id, fieldName, rawValue,
                            "Mã môn học không được để trống và tối đa 50 ký tự");
                }
                boolean duplicate = subjectRepository.findBySubjectCode(code)
                        .filter(existing -> !existing.getId().equals(id))
                        .isPresent();
                if (duplicate) {
                    return invalidResult("SUBJECT", id, fieldName, rawValue,
                            "Mã môn học '" + code + "' đã tồn tại");
                }
                subject.setSubjectCode(code);
            }
            case "subjectName" -> {
                String name = normalizeString(rawValue);
                if (name.isEmpty()) {
                    return invalidResult("SUBJECT", id, fieldName, rawValue, "Tên môn học không được để trống");
                }
                subject.setSubjectName(name);
            }
            case "defaultDuration" -> {
                Integer duration = parseInteger(rawValue);
                if (!ExamDurationPolicy.validChange(subject.getDefaultDuration(), duration)) {
                    return invalidResult("SUBJECT", id, fieldName, rawValue, ExamDurationPolicy.ERROR);
                }
                subject.setDefaultDuration(duration);
            }
            default -> throw new BusinessException("Trường '" + fieldName + "' không hỗ trợ sửa trực tiếp cho SUBJECT");
        }

        subjectRepository.save(subject);
        int remaining = scanMasterData().getTotalErrors();
        return InlineEditResultDTO.builder()
                .entityType("SUBJECT")
                .entityId(id)
                .fieldName(fieldName)
                .newValue(rawValue)
                .valid(true)
                .message("Đã cập nhật và kiểm tra hợp lệ dữ liệu môn học")
                .remainingErrors(remaining)
                .build();
    }

    private InlineEditResultDTO editStudent(Long id, String fieldName, Object rawValue) {
        Student student = studentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sinh viên với ID: " + id));

        switch (fieldName) {
            case "studentCode" -> {
                String code = normalizeString(rawValue);
                if (code.isEmpty() || code.length() > 20) {
                    return invalidResult("STUDENT", id, fieldName, rawValue,
                            "Mã số sinh viên không được để trống và tối đa 20 ký tự");
                }
                boolean duplicate = studentRepository.findByStudentCode(code)
                        .filter(existing -> !existing.getId().equals(id))
                        .isPresent();
                if (duplicate) {
                    return invalidResult("STUDENT", id, fieldName, rawValue,
                            "Mã số sinh viên '" + code + "' bị trùng lặp");
                }
                student.setStudentCode(code);
            }
            case "fullName" -> {
                String name = normalizeString(rawValue);
                if (name.isEmpty()) {
                    return invalidResult("STUDENT", id, fieldName, rawValue, "Họ tên sinh viên không được để trống");
                }
                student.setFullName(name);
            }
            default -> throw new BusinessException("Trường '" + fieldName + "' không hỗ trợ sửa trực tiếp cho STUDENT");
        }

        studentRepository.save(student);
        int remaining = scanMasterData().getTotalErrors();
        return InlineEditResultDTO.builder()
                .entityType("STUDENT")
                .entityId(id)
                .fieldName(fieldName)
                .newValue(rawValue)
                .valid(true)
                .message("Đã cập nhật và kiểm tra hợp lệ dữ liệu sinh viên")
                .remainingErrors(remaining)
                .build();
    }

    private InlineEditResultDTO editInvigilator(Long id, String fieldName, Object rawValue) {
        Invigilator invigilator = invigilatorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + id));

        switch (fieldName) {
            case "teacherCode" -> {
                String code = normalizeString(rawValue);
                if (code.isEmpty() || code.length() > 50) {
                    return invalidResult("INVIGILATOR", id, fieldName, rawValue,
                            "Mã giảng viên không được để trống và tối đa 50 ký tự");
                }
                boolean duplicate = invigilatorRepository.findByTeacherCode(code)
                        .filter(existing -> !existing.getId().equals(id))
                        .isPresent();
                if (duplicate) {
                    return invalidResult("INVIGILATOR", id, fieldName, rawValue,
                            "Mã giảng viên '" + code + "' bị trùng lặp");
                }
                invigilator.setTeacherCode(code);
            }
            case "fullName" -> {
                String name = normalizeString(rawValue);
                if (name.isEmpty()) {
                    return invalidResult("INVIGILATOR", id, fieldName, rawValue,
                            "Họ tên giảng viên không được để trống");
                }
                invigilator.setFullName(name);
            }
            case "maxDutySlots" -> {
                Integer slots = parseInteger(rawValue);
                if (slots == null || slots <= 0 || slots > MAX_DUTY_SLOTS) {
                    return invalidResult("INVIGILATOR", id, fieldName, rawValue,
                            "Định mức ca coi thi phải từ 1 đến " + MAX_DUTY_SLOTS);
                }
                invigilator.setMaxDutySlots(slots);
            }
            default ->
                throw new BusinessException("Trường '" + fieldName + "' không hỗ trợ sửa trực tiếp cho INVIGILATOR");
        }

        invigilatorRepository.save(invigilator);
        int remaining = scanMasterData().getTotalErrors();
        return InlineEditResultDTO.builder()
                .entityType("INVIGILATOR")
                .entityId(id)
                .fieldName(fieldName)
                .newValue(rawValue)
                .valid(true)
                .message("Đã cập nhật và kiểm tra hợp lệ dữ liệu giảng viên")
                .remainingErrors(remaining)
                .build();
    }

    private int scanRooms(List<DataScanIssueDTO> issues) {
        int count = 0;
        List<Room> rooms = roomRepository.findAll();
        Map<String, Integer> codeCounts = new HashMap<>();
        for (Room r : rooms) {
            if (r.getRoomCode() != null && !r.getRoomCode().isBlank()) {
                String key = r.getRoomCode().trim().toUpperCase(Locale.ROOT);
                codeCounts.merge(key, 1, Integer::sum);
            }
        }
        for (int i = 0; i < rooms.size(); i++) {
            Room room = rooms.get(i);
            int row = i + 1;
            String code = room.getRoomCode() == null ? "" : room.getRoomCode().trim();
            if (code.isEmpty()) {
                issues.add(issue("ROOM", room.getId(), row, "(Trống)", "roomCode", room.getRoomCode(),
                        "Mã phòng thi bị trống"));
                count++;
            } else if (codeCounts.getOrDefault(code.toUpperCase(Locale.ROOT), 0) > 1) {
                issues.add(issue("ROOM", room.getId(), row, code, "roomCode", code,
                        "Trùng mã phòng thi '" + code + "'"));
                count++;
            }
            if (room.getCapacity() <= 0 || room.getCapacity() > MAX_ROOM_CAPACITY) {
                issues.add(issue("ROOM", room.getId(), row, code.isEmpty() ? "#" + room.getId() : code,
                        "capacity", room.getCapacity(),
                        "Sức chứa phòng thi không hợp lệ (" + room.getCapacity() + "), yêu cầu 1–"
                                + MAX_ROOM_CAPACITY));
                count++;
            }
            if (room.getFloor() < 1) {
                issues.add(issue("ROOM", room.getId(), row, code.isEmpty() ? "#" + room.getId() : code,
                        "floor", room.getFloor(), "Số tầng phải >= 1"));
                count++;
            }
            if (room.getRoomType() != null && !room.getRoomType().isBlank()) {
                String normalizedType = room.getRoomType().trim().toUpperCase(Locale.ROOT);
                if (!VALID_ROOM_TYPES.contains(normalizedType)) {
                    issues.add(issue("ROOM", room.getId(), row, code.isEmpty() ? "#" + room.getId() : code,
                            "roomType", room.getRoomType(),
                            "Loại phòng không hợp lệ ('" + room.getRoomType() + "')"));
                    count++;
                }
            }
        }
        return count;
    }

    private int scanStudents(List<DataScanIssueDTO> issues) {
        int count = 0;
        List<Student> students = studentRepository.findAll();
        Map<String, Integer> codeCounts = new HashMap<>();
        for (Student s : students) {
            if (s.getStudentCode() != null && !s.getStudentCode().isBlank()) {
                codeCounts.merge(s.getStudentCode().trim().toUpperCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        for (int i = 0; i < students.size(); i++) {
            Student student = students.get(i);
            int row = i + 1;
            String code = student.getStudentCode() == null ? "" : student.getStudentCode().trim();
            if (code.isEmpty()) {
                issues.add(issue("STUDENT", student.getId(), row, "(Trống)", "studentCode", student.getStudentCode(),
                        "Mã số sinh viên bị trống"));
                count++;
            } else if (codeCounts.getOrDefault(code.toUpperCase(Locale.ROOT), 0) > 1) {
                issues.add(issue("STUDENT", student.getId(), row, code, "studentCode", code,
                        "Trùng MSSV '" + code + "'"));
                count++;
            }
            if (student.getFullName() == null || student.getFullName().isBlank()) {
                issues.add(issue("STUDENT", student.getId(), row, code.isEmpty() ? "#" + student.getId() : code,
                        "fullName", student.getFullName(), "Họ tên sinh viên bị trống"));
                count++;
            }
        }
        return count;
    }

    private int scanSubjects(List<DataScanIssueDTO> issues) {
        int count = 0;
        List<Subject> subjects = subjectRepository.findAll();
        Map<String, Integer> codeCounts = new HashMap<>();
        for (Subject s : subjects) {
            if (s.getSubjectCode() != null && !s.getSubjectCode().isBlank()) {
                codeCounts.merge(s.getSubjectCode().trim().toUpperCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        for (int i = 0; i < subjects.size(); i++) {
            Subject subject = subjects.get(i);
            int row = i + 1;
            String code = subject.getSubjectCode() == null ? "" : subject.getSubjectCode().trim();
            if (code.isEmpty()) {
                issues.add(issue("SUBJECT", subject.getId(), row, "(Trống)", "subjectCode", subject.getSubjectCode(),
                        "Mã môn học bị trống"));
                count++;
            } else if (codeCounts.getOrDefault(code.toUpperCase(Locale.ROOT), 0) > 1) {
                issues.add(issue("SUBJECT", subject.getId(), row, code, "subjectCode", code,
                        "Trùng mã môn học '" + code + "'"));
                count++;
            }
            if (subject.getSubjectName() == null || subject.getSubjectName().isBlank()) {
                issues.add(issue("SUBJECT", subject.getId(), row, code.isEmpty() ? "#" + subject.getId() : code,
                        "subjectName", subject.getSubjectName(), "Tên môn học bị trống"));
                count++;
            }
            if (!ExamDurationPolicy.allowed(subject.getDefaultDuration())) {
                issues.add(issue("SUBJECT", subject.getId(), row, code.isEmpty() ? "#" + subject.getId() : code,
                        "defaultDuration", subject.getDefaultDuration(), ExamDurationPolicy.ERROR));
                count++;
            }
            if (subject.getExpectedStudents() < 0) {
                issues.add(issue("SUBJECT", subject.getId(), row, code.isEmpty() ? "#" + subject.getId() : code,
                        "expectedStudents", subject.getExpectedStudents(),
                        "Số sinh viên dự kiến không được là số âm"));
                count++;
            }
        }
        return count;
    }

    private int scanInvigilators(List<DataScanIssueDTO> issues) {
        int count = 0;
        List<Invigilator> invigilators = invigilatorRepository.findAll();
        Map<String, Integer> codeCounts = new HashMap<>();
        for (Invigilator inv : invigilators) {
            if (inv.getTeacherCode() != null && !inv.getTeacherCode().isBlank()) {
                codeCounts.merge(inv.getTeacherCode().trim().toUpperCase(Locale.ROOT), 1, Integer::sum);
            }
        }
        for (int i = 0; i < invigilators.size(); i++) {
            Invigilator inv = invigilators.get(i);
            int row = i + 1;
            String code = inv.getTeacherCode() == null ? "" : inv.getTeacherCode().trim();
            if (code.isEmpty()) {
                issues.add(issue("INVIGILATOR", inv.getId(), row, "(Trống)", "teacherCode", inv.getTeacherCode(),
                        "Mã giảng viên bị trống"));
                count++;
            } else if (codeCounts.getOrDefault(code.toUpperCase(Locale.ROOT), 0) > 1) {
                issues.add(issue("INVIGILATOR", inv.getId(), row, code, "teacherCode", code,
                        "Trùng mã giảng viên '" + code + "'"));
                count++;
            }
            if (inv.getFullName() == null || inv.getFullName().isBlank()) {
                issues.add(issue("INVIGILATOR", inv.getId(), row, code.isEmpty() ? "#" + inv.getId() : code,
                        "fullName", inv.getFullName(), "Họ tên giảng viên bị trống"));
                count++;
            }
            if (inv.getMaxDutySlots() <= 0 || inv.getMaxDutySlots() > MAX_DUTY_SLOTS) {
                issues.add(issue("INVIGILATOR", inv.getId(), row, code.isEmpty() ? "#" + inv.getId() : code,
                        "maxDutySlots", inv.getMaxDutySlots(),
                        "Định mức ca coi thi không hợp lệ (" + inv.getMaxDutySlots() + ")"));
                count++;
            }
        }
        return count;
    }

    private DataScanIssueDTO issue(
            String entityType,
            Long entityId,
            int rowNumber,
            String recordCode,
            String fieldName,
            Object currentValue,
            String reason) {
        return DataScanIssueDTO.builder()
                .issueKey(entityType + "-" + entityId + "-" + fieldName)
                .entityType(entityType)
                .entityId(entityId)
                .rowNumber(rowNumber)
                .recordCode(recordCode)
                .fieldName(fieldName)
                .currentValue(currentValue)
                .reason(reason)
                .severity("ERROR")
                .build();
    }

    private InlineEditResultDTO invalidResult(
            String entityType,
            Long entityId,
            String fieldName,
            Object rawValue,
            String message) {
        int remaining = scanMasterData().getTotalErrors();
        return InlineEditResultDTO.builder()
                .entityType(entityType)
                .entityId(entityId)
                .fieldName(fieldName)
                .newValue(rawValue)
                .valid(false)
                .message(message)
                .remainingErrors(remaining)
                .build();
    }

    private Integer parseInteger(Object rawValue) {
        if (rawValue == null) {
            return null;
        }
        if (rawValue instanceof Number num) {
            double val = num.doubleValue();
            if (!Double.isFinite(val) || val != Math.rint(val)
                    || val < Integer.MIN_VALUE || val > Integer.MAX_VALUE) {
                return null;
            }
            return (int) val;
        }
        try {
            return Integer.parseInt(rawValue.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String normalizeString(Object rawValue) {
        return rawValue == null ? "" : rawValue.toString().trim();
    }
}
