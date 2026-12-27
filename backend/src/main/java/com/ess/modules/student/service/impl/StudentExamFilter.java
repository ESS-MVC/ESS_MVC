package com.ess.modules.student.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Chuẩn hóa và áp dụng bộ lọc/ sắp xếp lịch thi cá nhân. */
@Component
public class StudentExamFilter {

    public String buildCacheKey(
            String mssv,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    ) {
        return mssv + "|" + normalizeKeyPart(semester) + "|" + normalizeKeyPart(batch) + "|"
                + normalizeKeyPart(date) + "|" + (slot == null ? "" : slot) + "|"
                + normalizeKeyPart(subject) + "|" + normalizeKeyPart(room) + "|"
                + normalizeKeyPart(faculty);
    }

    public List<StudentPersonalExamDTO> apply(
            List<StudentPersonalExamDTO> exams,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    ) {
        String normalizedSemester = normalizeFilter(semester);
        String batchFilter = normalizeFilter(batch);
        String subjectFilter = normalizeFilter(subject);
        String roomFilter = normalizeFilter(room);
        String facultyFilter = normalizeFilter(faculty);
        LocalDate parsedDate = parseDateFilter(date);

        List<StudentPersonalExamDTO> filtered = exams.stream()
                .filter(e -> matchesSemester(e, normalizedSemester))
                .filter(e -> matchesBatch(e, batchFilter))
                .filter(e -> parsedDate == null || parsedDate.toString().equals(e.getExamDate()))
                .filter(e -> slot == null || slot == e.getTimeSlot())
                .filter(e -> subjectFilter == null || subjectFilter.equalsIgnoreCase(nullToEmpty(e.getSubjectCode())))
                .filter(e -> roomFilter == null || roomFilter.equalsIgnoreCase(nullToEmpty(e.getRoomCode())))
                .filter(e -> facultyFilter == null || nullToEmpty(e.getFaculty()).toLowerCase(Locale.ROOT)
                        .contains(facultyFilter.toLowerCase(Locale.ROOT)))
                .collect(Collectors.toCollection(ArrayList::new));

        filtered.sort(Comparator
                .comparing(StudentPersonalExamDTO::getExamDate, Comparator.nullsLast(String::compareTo))
                .thenComparingInt(StudentPersonalExamDTO::getTimeSlot));
        return filtered;
    }

    public String normalizeFilter(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String normalizeKeyPart(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private LocalDate parseDateFilter(String date) {
        String normalized = normalizeFilter(date);
        if (normalized == null) {
            return null;
        }
        try {
            return LocalDate.parse(normalized);
        } catch (RuntimeException e) {
            throw new BusinessException("Ngày thi không hợp lệ, vui lòng dùng định dạng yyyy-MM-dd");
        }
    }

    private boolean matchesSemester(StudentPersonalExamDTO exam, String semester) {
        if (semester == null || semester.isBlank()) {
            return true;
        }
        return semester.equalsIgnoreCase(nullToEmpty(exam.getAcademicTerm()));
    }

    private boolean matchesBatch(StudentPersonalExamDTO exam, String batch) {
        if (batch == null || batch.isBlank()) {
            return true;
        }
        return batch.equalsIgnoreCase(nullToEmpty(exam.getExamBatchCode()))
                || batch.equalsIgnoreCase(nullToEmpty(exam.getAcademicTerm()))
                || (exam.getScheduleId() != null && batch.equals(String.valueOf(exam.getScheduleId())));
    }

    private String nullToEmpty(String value) {
        return value != null ? value : "";
    }
}
