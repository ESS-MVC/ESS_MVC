package com.ess.modules.student.service.impl;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ESS-53: Chọn kỳ thi mặc định theo quy tắc thời gian rõ ràng trên tập lịch hợp lệ của chính sinh viên:
 * 1. Kỳ có khoảng ngày chứa hôm nay; 2. Kỳ sắp tới gần nhất; 3. Kỳ quá khứ gần nhất; cuối cùng là kỳ mới nhất có ngày thi.
 */
@Component
@RequiredArgsConstructor
public class StudentExamSemesterResolver {

    private final ExamScheduleRepository examScheduleRepository;
    private final StudentExamFilter examFilter;

    public String resolveCurrentSemester(List<StudentPersonalExamDTO> exams) {
        Map<Long, ExamSchedule> schedulesById = new HashMap<>();
        for (ExamSchedule schedule : examScheduleRepository.findAll()) {
            if (schedule != null && !StudentExamScheduleVisibility.isHiddenFromStudent(schedule)) {
                schedulesById.put(schedule.getId(), schedule);
            }
        }
        Map<String, TermInfo> terms = new LinkedHashMap<>();
        for (StudentPersonalExamDTO exam : exams) {
            String term = examFilter.normalizeFilter(exam.getAcademicTerm());
            if (term == null && exam.getScheduleId() != null) {
                ExamSchedule schedule = schedulesById.get(exam.getScheduleId());
                if (schedule != null && schedule.getAcademicTerm() != null && !schedule.getAcademicTerm().isBlank()) {
                    term = schedule.getAcademicTerm().trim();
                }
            }
            if (term == null) {
                continue;
            }
            TermInfo info = terms.computeIfAbsent(term, TermInfo::new);
            LocalDate examDate = parseExamDate(exam.getExamDate());
            if (examDate != null) {
                info.dates.add(examDate);
                info.start = info.start == null || examDate.isBefore(info.start) ? examDate : info.start;
                info.end = info.end == null || examDate.isAfter(info.end) ? examDate : info.end;
            }
            if (exam.getScheduleId() != null) {
                ExamSchedule schedule = schedulesById.get(exam.getScheduleId());
                if (schedule != null) {
                    if (schedule.getStartDate() != null) {
                        info.start = schedule.getStartDate();
                    }
                    if (schedule.getEndDate() != null) {
                        info.end = schedule.getEndDate();
                    }
                }
            }
        }
        if (terms.isEmpty()) {
            return fallbackLatestTerm(exams);
        }

        LocalDate today = LocalDate.now();
        TermInfo chosen = null;
        for (TermInfo info : terms.values()) {
            if (info.start != null && info.end != null
                    && !today.isBefore(info.start) && !today.isAfter(info.end)) {
                    if (chosen == null || isPreferredTerm(info, chosen, true)) {
                        chosen = info;
                    }
                }
        }
        if (chosen == null) {
            for (TermInfo info : terms.values()) {
                if (info.start != null && !info.start.isBefore(today)) {
                    if (chosen == null || isPreferredTerm(info, chosen, false)) {
                        chosen = info;
                    }
                }
            }
        }
        if (chosen == null) {
            for (TermInfo info : terms.values()) {
                if (info.start != null && info.start.isBefore(today)) {
                    if (chosen == null || isPreferredTerm(info, chosen, true)) {
                        chosen = info;
                    }
                }
            }
        }
        return chosen != null ? chosen.term : fallbackLatestTerm(exams);
    }

    private boolean isPreferredTerm(TermInfo candidate, TermInfo current, boolean later) {
        if (candidate.start.isAfter(current.start)) {
            return later;
        }
        if (candidate.start.isBefore(current.start)) {
            return !later;
        }
        // ESS-178: trùng ngày bắt đầu -> tiêu chí phụ ổn định là tên học kỳ (HK1 trước HK2).
        return candidate.term.compareTo(current.term) < 0;
    }

    private String fallbackLatestTerm(List<StudentPersonalExamDTO> exams) {
        String latestTerm = null;
        LocalDate latestDate = null;
        for (StudentPersonalExamDTO exam : exams) {
            String term = examFilter.normalizeFilter(exam.getAcademicTerm());
            if (term == null) {
                continue;
            }
            LocalDate examDate = parseExamDate(exam.getExamDate());
            if (latestDate == null || (examDate != null && examDate.isAfter(latestDate))) {
                latestDate = examDate;
                latestTerm = term;
            }
        }
        return latestTerm;
    }

    private LocalDate parseExamDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class TermInfo {
        private final String term;
        private LocalDate start;
        private LocalDate end;
        private final List<LocalDate> dates = new ArrayList<>();

        private TermInfo(String term) {
            this.term = term;
        }
    }
}
