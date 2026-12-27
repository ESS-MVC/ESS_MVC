package com.ess.modules.room.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.enums.RoomType;
import com.ess.common.util.ExamDurationPolicy;
import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DataValidationScannerServiceImpl implements DataValidationScannerService {

    private static final int MAX_ROOM_CAPACITY = 500;
    private static final int MAX_DUTY_SLOTS = 30;
    private static final int MIN_SLOT = 1;
    private static final int MAX_SLOT = 4;

    private static final Set<String> LAB_ROOM_TYPES = Set.of("LAB", "COMPUTER_ROOM");
    private static final Set<String> SPECIAL_ROOM_TYPES = Set.of("LAB", "COMPUTER_ROOM", "AUDITORIUM");
    private static final Set<String> FINALIZED_SCHEDULE_STATUSES = Set.of("ARCHIVED", "PUBLISHED", "COMPLETED");

    private final RoomRepository roomRepository;
    private final StudentRepository studentRepository;
    private final SubjectRepository subjectRepository;
    private final InvigilatorRepository invigilatorRepository;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final ExamScheduleRepository examScheduleRepository;

    @Override
    @Transactional(readOnly = true)
    public ValidationReportDTO validateAll() {
        long startNanos = System.nanoTime();

        List<Room> rooms = safeList(roomRepository.findAll());
        List<Student> students = safeList(studentRepository.findAll());
        List<Subject> subjects = safeList(subjectRepository.findAll());
        List<Invigilator> invigilators = safeList(invigilatorRepository.findAll());
        List<LecturerBusyTime> busyTimes = safeList(lecturerBusyTimeRepository.findAll());
        List<ExamSchedule> schedules = safeList(examScheduleRepository.findAll());

        List<ErrorDetail> errors = new ArrayList<>();
        Map<String, Integer> errorsByEntity = new LinkedHashMap<>();

        int roomErrors = scanRooms(rooms, errors);
        int studentErrors = scanStudents(students, errors);
        Set<String> activeRoomTypes = extractActiveRoomTypes(rooms);
        int subjectErrors = scanSubjects(subjects, activeRoomTypes, errors);
        int invigilatorErrors = scanInvigilators(invigilators, errors);
        int busyTimeErrors = scanBusyTimes(busyTimes, invigilators, schedules, errors);

        errorsByEntity.put("ROOM", roomErrors);
        errorsByEntity.put("STUDENT", studentErrors);
        errorsByEntity.put("SUBJECT", subjectErrors);
        errorsByEntity.put("INVIGILATOR", invigilatorErrors);
        errorsByEntity.put("BUSY_TIME", busyTimeErrors);

        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        int totalRecords = rooms.size() + students.size() + subjects.size() + invigilators.size() + busyTimes.size();

        return ValidationReportDTO.builder()
                .isValid(errors.isEmpty())
                .totalErrors(errors.size())
                .totalRecordsScanned(totalRecords)
                .scanDurationMs(durationMs)
                .scannedAt(LocalDateTime.now())
                .errorsByEntity(errorsByEntity)
                .errors(errors)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public ValidationReportDTO getLatestValidationReport() {
        return validateAll();
    }

    private int scanRooms(List<Room> rooms, List<ErrorDetail> errors) {
        int before = errors.size();
        Map<String, Integer> codeCounts = new HashMap<>(rooms.size() * 2);
        for (Room room : rooms) {
            if (room.getRoomCode() != null && !room.getRoomCode().isBlank()) {
                codeCounts.merge(normalizeKey(room.getRoomCode()), 1, Integer::sum);
            }
        }

        for (int i = 0; i < rooms.size(); i++) {
            Room room = rooms.get(i);
            int row = i + 1;
            String code = room.getRoomCode() == null ? "" : room.getRoomCode().trim();

            if (code.isEmpty()) {
                errors.add(detail(row, "ROOM", "roomCode", room.getRoomCode(), "Mã phòng thi không được để trống"));
            } else if (codeCounts.getOrDefault(normalizeKey(code), 0) > 1) {
                errors.add(detail(row, "ROOM", "roomCode", code, "Trùng mã phòng thi '" + code + "'"));
            }

            if (room.getCapacity() <= 0 || room.getCapacity() > MAX_ROOM_CAPACITY) {
                errors.add(detail(row, "ROOM", "capacity", room.getCapacity(),
                        "Sức chứa phòng thi phải từ 1 đến " + MAX_ROOM_CAPACITY + " chỗ"));
            }

            if (room.getFloor() < 1) {
                errors.add(detail(row, "ROOM", "floor", room.getFloor(), "Số tầng phòng thi phải >= 1"));
            }

            String roomType = room.getRoomType() == null ? "" : room.getRoomType().trim().toUpperCase(Locale.ROOT);
            if (!RoomType.isCanonical(roomType)) {
                errors.add(detail(row, "ROOM", "roomType", room.getRoomType(),
                        "Loại phòng không hợp lệ (chỉ hỗ trợ STANDARD, LAB, COMPUTER_ROOM, AUDITORIUM, DRAWING)"));
            }
        }
        return errors.size() - before;
    }

    private int scanStudents(List<Student> students, List<ErrorDetail> errors) {
        int before = errors.size();
        Map<String, Integer> codeCounts = new HashMap<>(students.size() * 2);
        for (Student student : students) {
            if (student.getStudentCode() != null && !student.getStudentCode().isBlank()) {
                codeCounts.merge(normalizeKey(student.getStudentCode()), 1, Integer::sum);
            }
        }

        for (int i = 0; i < students.size(); i++) {
            Student student = students.get(i);
            int row = i + 1;
            String code = student.getStudentCode() == null ? "" : student.getStudentCode().trim();

            if (code.isEmpty()) {
                errors.add(detail(row, "STUDENT", "studentCode", student.getStudentCode(),
                        "Mã số sinh viên không được để trống"));
            } else if (codeCounts.getOrDefault(normalizeKey(code), 0) > 1) {
                errors.add(detail(row, "STUDENT", "studentCode", code, "Trùng MSSV '" + code + "'"));
            }

            if (student.getFullName() == null || student.getFullName().isBlank()) {
                errors.add(detail(row, "STUDENT", "fullName", student.getFullName(),
                        "Họ tên sinh viên không được để trống"));
            }
        }
        return errors.size() - before;
    }

    private int scanSubjects(List<Subject> subjects, Set<String> activeRoomTypes, List<ErrorDetail> errors) {
        int before = errors.size();
        Map<String, Integer> codeCounts = new HashMap<>(subjects.size() * 2);
        for (Subject subject : subjects) {
            if (subject.getSubjectCode() != null && !subject.getSubjectCode().isBlank()) {
                codeCounts.merge(normalizeKey(subject.getSubjectCode()), 1, Integer::sum);
            }
        }

        boolean hasActiveLabRoom = activeRoomTypes.stream().anyMatch(LAB_ROOM_TYPES::contains);
        boolean hasActiveSpecialRoom = activeRoomTypes.stream().anyMatch(SPECIAL_ROOM_TYPES::contains);

        for (int i = 0; i < subjects.size(); i++) {
            Subject subject = subjects.get(i);
            int row = i + 1;
            String code = subject.getSubjectCode() == null ? "" : subject.getSubjectCode().trim();

            if (code.isEmpty()) {
                errors.add(detail(row, "SUBJECT", "subjectCode", subject.getSubjectCode(),
                        "Mã môn học không được để trống"));
            } else if (codeCounts.getOrDefault(normalizeKey(code), 0) > 1) {
                errors.add(detail(row, "SUBJECT", "subjectCode", code, "Trùng mã môn học '" + code + "'"));
            }

            if (subject.getSubjectName() == null || subject.getSubjectName().isBlank()) {
                errors.add(detail(row, "SUBJECT", "subjectName", subject.getSubjectName(),
                        "Tên môn học không được để trống"));
            }

            if (!ExamDurationPolicy.allowed(subject.getDefaultDuration())) {
                errors.add(detail(row, "SUBJECT", "defaultDuration", subject.getDefaultDuration(),
                        ExamDurationPolicy.ERROR));
            }

            if (subject.getExpectedStudents() < 0) {
                errors.add(detail(row, "SUBJECT", "expectedStudents", subject.getExpectedStudents(),
                        "Sĩ số dự kiến không được âm"));
            }

            String examFormat = subject.getExamFormat() == null ? "" : subject.getExamFormat().trim().toUpperCase(Locale.ROOT);
            String specialReq = subject.getSpecialRoomRequirement() == null
                    ? "NONE"
                    : subject.getSpecialRoomRequirement().trim().toUpperCase(Locale.ROOT);

            var roomNeed = ExamRoomPolicy.roomNeed(subject);
            if (roomNeed == ExamRoomPolicy.RoomNeed.CONFLICTING) {
                errors.add(detail(row, "SUBJECT", "specialRoomRequirement", specialReq,
                        "Yêu cầu phòng không hợp lệ theo quy tắc campus; kiểm tra dữ liệu lịch sử."));
            } else if ((roomNeed == ExamRoomPolicy.RoomNeed.PRACTICAL_LAB || roomNeed == ExamRoomPolicy.RoomNeed.LAB)
                    && !activeRoomTypes.contains(RoomType.LAB.name())) {
                errors.add(detail(row,"SUBJECT","specialRoomRequirement",specialReq,
                        "Môn cần phòng TH (LAB), không dùng phòng máy tính thay thế."));
            } else if (roomNeed == ExamRoomPolicy.RoomNeed.COMPUTER_ROOM
                    && !activeRoomTypes.contains(RoomType.COMPUTER_ROOM.name())) {
                errors.add(detail(row,"SUBJECT","specialRoomRequirement",specialReq,
                        "Môn yêu cầu phòng máy (COMPUTER_ROOM) nhưng chưa có phòng phù hợp."));
            }
        }
        return errors.size() - before;
    }

    private int scanInvigilators(List<Invigilator> invigilators, List<ErrorDetail> errors) {
        int before = errors.size();
        Map<String, Integer> codeCounts = new HashMap<>(invigilators.size() * 2);
        for (Invigilator inv : invigilators) {
            if (inv.getTeacherCode() != null && !inv.getTeacherCode().isBlank()) {
                codeCounts.merge(normalizeKey(inv.getTeacherCode()), 1, Integer::sum);
            }
        }

        for (int i = 0; i < invigilators.size(); i++) {
            Invigilator inv = invigilators.get(i);
            int row = i + 1;
            String code = inv.getTeacherCode() == null ? "" : inv.getTeacherCode().trim();

            if (code.isEmpty()) {
                errors.add(detail(row, "INVIGILATOR", "teacherCode", inv.getTeacherCode(),
                        "Mã giảng viên không được để trống"));
            } else if (codeCounts.getOrDefault(normalizeKey(code), 0) > 1) {
                errors.add(detail(row, "INVIGILATOR", "teacherCode", code, "Trùng mã giảng viên '" + code + "'"));
            }

            if (inv.getFullName() == null || inv.getFullName().isBlank()) {
                errors.add(detail(row, "INVIGILATOR", "fullName", inv.getFullName(),
                        "Họ tên giảng viên không được để trống"));
            }

            if (inv.getMaxDutySlots() <= 0 || inv.getMaxDutySlots() > MAX_DUTY_SLOTS) {
                errors.add(detail(row, "INVIGILATOR", "maxDutySlots", inv.getMaxDutySlots(),
                        "Định mức ca coi thi phải từ 1 đến " + MAX_DUTY_SLOTS));
            }
        }
        return errors.size() - before;
    }

    private int scanBusyTimes(
            List<LecturerBusyTime> busyTimes,
            List<Invigilator> invigilators,
            List<ExamSchedule> schedules,
            List<ErrorDetail> errors
    ) {
        int before = errors.size();
        if (busyTimes.isEmpty()) {
            return 0;
        }

        Set<Long> validTeacherIds = new HashSet<>(invigilators.size() * 2);
        for (Invigilator inv : invigilators) {
            if (inv.getId() != null) {
                validTeacherIds.add(inv.getId());
            }
        }

        // Only compare busy dates against active planning schedules (ignoring finalized/archived past terms)
        // so lecturers registering busy times for an upcoming term before its schedule exists are not falsely flagged.
        LocalDate minStart = null;
        LocalDate maxEnd = null;
        for (ExamSchedule schedule : schedules) {
            String status = schedule.getStatus() == null ? "" : schedule.getStatus().trim().toUpperCase(Locale.ROOT);
            if (FINALIZED_SCHEDULE_STATUSES.contains(status)) {
                continue;
            }
            if (schedule.getStartDate() != null && schedule.getEndDate() != null) {
                if (minStart == null || schedule.getStartDate().isBefore(minStart)) {
                    minStart = schedule.getStartDate();
                }
                if (maxEnd == null || schedule.getEndDate().isAfter(maxEnd)) {
                    maxEnd = schedule.getEndDate();
                }
            }
        }

        for (int i = 0; i < busyTimes.size(); i++) {
            LecturerBusyTime bt = busyTimes.get(i);
            int row = i + 1;

            if (bt.getTeacherId() == null || !validTeacherIds.contains(bt.getTeacherId())) {
                errors.add(detail(row, "BUSY_TIME", "teacherId", bt.getTeacherId(),
                        "Lịch bận tham chiếu đến giảng viên không tồn tại (ID: " + bt.getTeacherId() + ")"));
            }

            if (bt.getBusySlot() < MIN_SLOT || bt.getBusySlot() > MAX_SLOT) {
                errors.add(detail(row, "BUSY_TIME", "busySlot", bt.getBusySlot(),
                        "Ca bận giảng viên không hợp lệ (chỉ chấp nhận ca " + MIN_SLOT + "–" + MAX_SLOT + ")"));
            }

            if (bt.getBusyDate() == null) {
                errors.add(detail(row, "BUSY_TIME", "busyDate", null, "Ngày bận giảng viên không được để trống"));
            } else if (minStart != null && maxEnd != null
                    && (bt.getBusyDate().isBefore(minStart) || bt.getBusyDate().isAfter(maxEnd))) {
                errors.add(detail(row, "BUSY_TIME", "busyDate", bt.getBusyDate().toString(),
                        "Lịch bận giảng viên ngày " + bt.getBusyDate()
                                + " nằm ngoài khung kỳ thi (" + minStart + " đến " + maxEnd + ")"));
            }
        }
        return errors.size() - before;
    }

    private Set<String> extractActiveRoomTypes(List<Room> rooms) {
        Set<String> types = new HashSet<>();
        for (Room room : rooms) {
            if (room.isActive() && room.getCapacity() > 0 && room.getRoomType() != null) {
                types.add(room.getRoomType().trim().toUpperCase(Locale.ROOT));
            }
        }
        return types;
    }

    private ErrorDetail detail(int row, String entity, String field, Object rejectedValue, String reason) {
        return ErrorDetail.builder()
                .row(row)
                .entity(entity)
                .field(field)
                .rejectedValue(rejectedValue)
                .reason(reason)
                .build();
    }

    private String normalizeKey(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
