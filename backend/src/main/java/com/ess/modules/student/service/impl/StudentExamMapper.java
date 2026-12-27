package com.ess.modules.student.service.impl;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Ánh xạ đăng ký thi + ca thi sang DTO lịch thi cá nhân. */
@Component
public class StudentExamMapper {

    public StudentPersonalExamDTO toPersonalExamDTO(
            StudentRegistration reg,
            Map<String, EnrollmentType> enrollmentTypeBySubject,
            Map<Integer, ExamSlotConfig> slotConfigs,
            int studentCount
    ) {
        ExamSession session = reg.getExamSession();
        Subject subject = session.getSubject();
        Room room = session.getRoom();

        String subjectCode = subject != null ? subject.getSubjectCode() : "";
        String subjectName = subject != null ? subject.getSubjectName() : "";
        String examDate = session.getExamDate() != null ? session.getExamDate().toString() : "";
        String scheduleStatus = (session.getExamSchedule() != null && session.getExamSchedule().getStatus() != null)
                ? session.getExamSchedule().getStatus()
                : Objects.requireNonNullElse(session.getStatus(), "SCHEDULED");
        if ("ADJUSTED".equalsIgnoreCase(session.getStatus())) {
            scheduleStatus = "ADJUSTED";
        }

        EnrollmentType enrollmentType = enrollmentTypeBySubject.getOrDefault(
                subjectCode.toUpperCase(Locale.ROOT),
                EnrollmentType.REGULAR
        );

        String invigilatorNames = session.getInvigilators() == null ? "" : session.getInvigilators().stream()
                .map(Invigilator::getFullName)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(", "));
        String examFormat = subject != null && subject.getExamFormat() != null ? subject.getExamFormat() : "THEORY";
        String faculty = subject != null && subject.getFaculty() != null ? subject.getFaculty() : "";
        String academicTerm = session.getExamSchedule() != null && session.getExamSchedule().getAcademicTerm() != null
                ? session.getExamSchedule().getAcademicTerm()
                : "";
        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        String examBatchCode = !academicTerm.isBlank()
                ? academicTerm
                : (scheduleId != null ? "SCHEDULE-" + scheduleId : "");
        String note = switch (enrollmentType) {
            case RETAKE -> "Thi lại";
            case COMPOSITE -> "Học ghép";
            case ADVANCED -> "Học vượt";
            default -> "Chính quy";
        };

        return StudentPersonalExamDTO.builder()
                .sessionId(session.getId())
                .subjectCode(subjectCode)
                .subjectName(subjectName)
                .sbd(reg.getSbd() != null ? reg.getSbd() : "")
                .seatNumber(reg.getSeatNumber() != null ? reg.getSeatNumber() : 0)
                .roomCode(room != null ? room.getRoomCode() : "")
                .building(room != null && room.getBuilding() != null ? room.getBuilding() : "")
                .examDate(examDate)
                .timeSlot(session.getTimeSlot())
                .timeRange(ExamSlotTimeResolver.formatTimeRange(
                        session.getTimeSlot(), session.getDurationMinutes(), slotConfigs))
                .status(scheduleStatus)
                .enrollmentType(enrollmentType)
                .studentCount(studentCount)
                .invigilators(invigilatorNames)
                .examFormat(examFormat)
                .note(note)
                .faculty(faculty)
                .academicTerm(academicTerm)
                .durationMinutes(session.getDurationMinutes())
                .examBatchCode(examBatchCode)
                .scheduleId(scheduleId)
                .build();
    }
}
