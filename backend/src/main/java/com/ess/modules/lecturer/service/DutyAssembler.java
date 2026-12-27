package com.ess.modules.lecturer.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import com.ess.modules.student.entity.Subject;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Chuyển ExamSession sang TeacherDutyDTO và các quy tắc hiển thị trạng thái. */
@Component
@RequiredArgsConstructor
public class DutyAssembler {

    private final FacultyNameResolver facultyNameResolver;

    public TeacherDutyDTO toDto(
            ExamSession session,
            Long currentTeacherId,
            Map<Integer, ExamSlotConfig> slotConfigs,
            int studentCount
    ) {
        Subject subject = session.getSubject();
        Room room = session.getRoom();
        ExamSchedule schedule = session.getExamSchedule();
        List<TeacherDutyDTO.CoProctor> coProctors = session.getInvigilators() == null
                ? List.of()
                : session.getInvigilators().stream()
                        .filter(i -> i != null && i.getId() != null && !i.getId().equals(currentTeacherId))
                        .map(i -> TeacherDutyDTO.CoProctor.builder()
                                .teacherCode(i.getTeacherCode())
                                .fullName(i.getFullName())
                                .department(facultyNameResolver.resolve(i.getFacultyId()))
                                .phone(i.getPhone())
                                .email(i.getEmail())
                                .build())
                        .toList();
        TeacherDutyDTO.CoProctor coProctor = coProctors.isEmpty() ? null : coProctors.get(0);

        LocalTime[] timeBounds = ExamSlotTimeResolver.resolveTimeBounds(
                session.getTimeSlot(), session.getDurationMinutes(), slotConfigs);
        String startTime = timeBounds[0] != null ? timeBounds[0].format(DutyFormats.TIME_FORMATTER) : "";
        String endTime = timeBounds[1] != null ? timeBounds[1].format(DutyFormats.TIME_FORMATTER) : "";

        String status = schedule != null ? schedule.getStatus() : null;
        if ("ADJUSTED".equalsIgnoreCase(session.getStatus())) {
            status = "ADJUSTED";
        }

        long hoursUntil = computeHoursUntilExam(session.getExamDate(), timeBounds[0]);

        return TeacherDutyDTO.builder()
                .sessionId(session.getId())
                .examScheduleId(schedule != null ? schedule.getId() : null)
                .academicTerm(schedule != null ? schedule.getAcademicTerm() : null)
                .subjectCode(subject != null ? subject.getSubjectCode() : "")
                .subjectName(subject != null ? subject.getSubjectName() : "")
                .faculty(subject != null ? subject.getFaculty() : null)
                .roomCode(room != null ? room.getRoomCode() : "")
                .building(room != null && room.getBuilding() != null ? room.getBuilding() : "")
                .examDate(session.getExamDate() != null ? session.getExamDate().toString() : "")
                .timeSlot(session.getTimeSlot())
                .timeRange(ExamSlotTimeResolver.formatTimeRange(
                        session.getTimeSlot(), session.getDurationMinutes(), slotConfigs))
                .startTime(startTime)
                .endTime(endTime)
                .studentCount(studentCount)
                .coProctorName(coProctor != null ? coProctor.getFullName() : null)
                .coProctorCode(coProctor != null ? coProctor.getTeacherCode() : null)
                .coProctorDepartment(coProctor != null ? coProctor.getDepartment() : null)
                .coProctorPhone(coProctor != null ? coProctor.getPhone() : null)
                .coProctorEmail(coProctor != null ? coProctor.getEmail() : null)
                .coProctors(coProctors)
                .status(status)
                .statusLabel(formatStatusLabel(status))
                .hoursUntilExam(hoursUntil)
                .build();
    }

    public boolean isHiddenFromDuties(ExamSession session) {
        if (session == null || session.getExamSchedule() == null
                || session.getExamSchedule().getStatus() == null) return true;
        String status = session.getExamSchedule().getStatus().trim().toUpperCase(Locale.ROOT);
        return !"PUBLISHED".equals(status) && !"LOCKED".equals(status) && !"ADJUSTED".equals(status);
    }

    public String formatStatusLabel(String status) {
        if (status == null) {
            return "Chưa hoàn thiện";
        }
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "APPROVED", "PUBLISHED", "LOCKED", "CONFIRMED" -> "Đã xác nhận";
            case "ADJUSTED", "MODIFIED", "CHANGED" -> "Đã điều chỉnh";
            default -> "Chưa hoàn thiện";
        };
    }

    private long computeHoursUntilExam(LocalDate examDate, LocalTime startTime) {
        if (examDate == null || startTime == null) return 0L;
        return ChronoUnit.HOURS.between(LocalDateTime.now(), LocalDateTime.of(examDate, startTime));
    }
}
