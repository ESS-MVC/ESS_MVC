package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Saved-fitness pair contract. This is deliberately distinct from the current weighted comparison DTO. */
@FunctionalInterface
public interface StoredScheduleComparison {

    Map<String, Object> compareStoredFitness(Long first, Long second);

    static StoredScheduleComparison using(ExamScheduleRepository schedules) {
        return (first, second) -> comparePair(schedules, first, second);
    }

    private static Map<String, Object> comparePair(ExamScheduleRepository examScheduleRepository, Long scheduleId1, Long scheduleId2) {
        ExamSchedule s1 = examScheduleRepository.findById(scheduleId1)
                .orElseThrow(
                        () -> new BusinessException("Không tìm thấy lịch thi phương án 1 (ID: " + scheduleId1 + ")"));
        ExamSchedule s2 = examScheduleRepository.findById(scheduleId2)
                .orElseThrow(
                        () -> new BusinessException("Không tìm thấy lịch thi phương án 2 (ID: " + scheduleId2 + ")"));

        Map<String, Object> m1 = new LinkedHashMap<>();
        m1.put("id", s1.getId());
        m1.put("term", s1.getAcademicTerm());
        m1.put("fitnessScore", s1.getFitnessScore());
        m1.put("status", s1.getStatus());

        Map<String, Object> m2 = new LinkedHashMap<>();
        m2.put("id", s2.getId());
        m2.put("term", s2.getAcademicTerm());
        m2.put("fitnessScore", s2.getFitnessScore());
        m2.put("status", s2.getStatus());

        Map<String, Object> comparison = new HashMap<>();
        comparison.put("schedule1", m1);
        comparison.put("schedule2", m2);
        String recommended = s1.getFitnessScore() >= s2.getFitnessScore()
                ? "Phương án 1 (ID: " + s1.getId() + ")"
                : "Phương án 2 (ID: " + s2.getId() + ")";
        comparison.put("recommendedScheduleId", s1.getFitnessScore() >= s2.getFitnessScore() ? s1.getId() : s2.getId());
        comparison.put("recommendedSolution", recommended);
        comparison.put("evaluation", s1.getFitnessScore() >= s2.getFitnessScore()
                ? "Phương án 1 tối ưu hơn với điểm Fitness " + s1.getFitnessScore()
                : "Phương án 2 tối ưu hơn với điểm Fitness " + s2.getFitnessScore());

        return comparison;
    }

}
