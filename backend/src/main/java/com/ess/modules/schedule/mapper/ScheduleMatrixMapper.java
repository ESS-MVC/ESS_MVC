package com.ess.modules.schedule.mapper;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.*;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

@Component
public class ScheduleMatrixMapper {

    public ScheduleSummaryDTO toSummary(ExamSchedule schedule, long totalSessions) {
        return ScheduleSummaryDTO.builder()
                .id(schedule.getId())
                .academicTerm(schedule.getAcademicTerm())
                .status(schedule.getStatus())
                .fitnessScore(schedule.getFitnessScore())
                .locked(schedule.isLocked())
                .startDate(schedule.getStartDate())
                .endDate(schedule.getEndDate())
                .totalSessions(totalSessions)
                .build();
    }

    public MatrixRoomDTO toMatrixRoom(Room room) {
        return MatrixRoomDTO.builder()
                .roomId(room.getId())
                .roomCode(room.getRoomCode())
                .building(room.getBuilding())
                .floor(room.getFloor())
                .capacity(room.getCapacity())
                .roomType(room.getRoomType())
                .build();
    }

    public MatrixSlotDTO toMatrixSlot(LocalDate examDate, int timeSlot) {
        return toMatrixSlot(examDate, timeSlot, null);
    }

    public MatrixSlotDTO toMatrixSlot(LocalDate examDate, int timeSlot, String timeRange) {
        return MatrixSlotDTO.builder()
                .examDate(examDate)
                .timeSlot(timeSlot)
                .label("Ca " + timeSlot)
                .timeRange(timeRange)
                .build();
    }

    public MatrixSessionDTO toMatrixSession(ExamSession session) {
        return toMatrixSessionInternal(session, null);
    }

    public MatrixSessionDTO toMatrixSession(ExamSession session, int studentCount) {
        return toMatrixSessionInternal(session, studentCount);
    }

    private MatrixSessionDTO toMatrixSessionInternal(ExamSession session, Integer projectedStudentCount) {
        Room room = session.getRoom();
        Subject subject = session.getSubject();
        List<MatrixInvigilatorDTO> invigilators = session.getInvigilators() == null
                ? Collections.emptyList()
                : session.getInvigilators().stream().map(this::toInvigilator).toList();
        int studentCount = projectedStudentCount != null
                ? projectedStudentCount
                : session.getRegistrations() == null ? 0 : session.getRegistrations().size();

        return MatrixSessionDTO.builder()
                .sessionId(session.getId())
                .examDate(session.getExamDate())
                .timeSlot(session.getTimeSlot())
                .durationMinutes(session.getDurationMinutes())
                .roomId(room != null ? room.getId() : null)
                .roomCode(room != null ? room.getRoomCode() : null)
                .building(room != null ? room.getBuilding() : null)
                .subjectId(subject != null ? subject.getId() : null)
                .subjectCode(subject != null ? subject.getSubjectCode() : null)
                .subjectName(subject != null ? subject.getSubjectName() : null)
                .generalSubject(subject != null && subject.isGeneral())
                .studentCount(studentCount)
                .roomCapacity(room != null ? room.getCapacity() : 0)
                .status(session.getStatus())
                .invigilators(invigilators)
                .build();
    }

    private MatrixInvigilatorDTO toInvigilator(Invigilator invigilator) {
        return MatrixInvigilatorDTO.builder()
                .id(invigilator.getId())
                .teacherCode(invigilator.getTeacherCode())
                .fullName(invigilator.getFullName())
                .departmentId(invigilator.getDepartmentId())
                .build();
    }
}
