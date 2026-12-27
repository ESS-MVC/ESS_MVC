package com.ess.modules.lecturer.service;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/** Áp dụng toàn bộ bộ lọc của ESS-54: ngày/khoảng thời gian, học kỳ, đợt thi, ca, môn, phòng, khoa. */
@Component
public class DutyFilterMatcher {

    public boolean matches(
            ExamSession session,
            TeacherDutyFilter filter,
            LocalDate exactDate,
            String range,
            LocalDate today
    ) {
        if (!matchesDateFilter(session.getExamDate(), exactDate, range, today)) {
            return false;
        }

        ExamSchedule schedule = session.getExamSchedule();

        String academicTerm = normalizeText(filter.academicTerm());
        if (academicTerm != null) {
            String sessionTerm = schedule != null ? normalizeText(schedule.getAcademicTerm()) : null;
            if (!academicTerm.equals(sessionTerm)) {
                return false;
            }
        }

        if (filter.examScheduleId() != null) {
            if (schedule == null || !filter.examScheduleId().equals(schedule.getId())) {
                return false;
            }
        }

        if (filter.timeSlot() != null && filter.timeSlot() != session.getTimeSlot()) {
            return false;
        }

        String subjectCode = normalizeText(filter.subjectCode());
        if (subjectCode != null) {
            String sessionSubject = session.getSubject() != null
                    ? normalizeText(session.getSubject().getSubjectCode()) : null;
            if (!subjectCode.equals(sessionSubject)) {
                return false;
            }
        }

        String roomCode = normalizeText(filter.roomCode());
        if (roomCode != null) {
            String sessionRoom = session.getRoom() != null
                    ? normalizeText(session.getRoom().getRoomCode()) : null;
            if (!roomCode.equals(sessionRoom)) {
                return false;
            }
        }

        String faculty = normalizeText(filter.faculty());
        if (faculty != null) {
            String sessionFaculty = session.getSubject() != null
                    ? normalizeText(session.getSubject().getFaculty()) : null;
            if (sessionFaculty == null || !sessionFaculty.contains(faculty)) {
                return false;
            }
        }

        return true;
    }

    public boolean matchesDateFilter(LocalDate examDate, LocalDate exactDate, String range, LocalDate today) {
        if (examDate == null) return false;
        if (exactDate != null) {
            return examDate.equals(exactDate);
        }
        if ("WEEK".equals(range)) {
            LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate weekEnd = weekStart.plusDays(6);
            return !examDate.isBefore(weekStart) && !examDate.isAfter(weekEnd);
        }
        if ("MONTH".equals(range)) {
            LocalDate monthStart = today.withDayOfMonth(1);
            LocalDate monthEnd = today.with(TemporalAdjusters.lastDayOfMonth());
            return !examDate.isBefore(monthStart) && !examDate.isAfter(monthEnd);
        }
        return true;
    }

    public String normalizeText(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }
}
