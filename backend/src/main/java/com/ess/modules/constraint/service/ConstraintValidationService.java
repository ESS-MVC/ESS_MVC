package com.ess.modules.constraint.service;

import com.ess.modules.constraint.dto.SoftPenaltyReportDTO;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ConstraintValidationService {

    private final HardConstraintValidator hardConstraintValidator;
    private final SoftConstraintEvaluator softConstraintEvaluator;
    private final ConstraintConfigService constraintConfigService;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;

    public List<Conflict> validate9HardConstraints(ExamSession session) {
        if (session == null) {
            return Collections.emptyList();
        }
        List<BusyTimeDTO> busyTimes = loadAllBusyTimes();
        return hardConstraintValidator.validateAll9HardConstraints(List.of(session), busyTimes, true);
    }

    public List<Conflict> validateAllSessions(List<ExamSession> sessions) {
        return hardConstraintValidator.validateAll9HardConstraints(sessions, loadAllBusyTimes(), true);
    }

    public double calculateSoftPenalty(ExamSchedule schedule) {
        if (schedule == null || schedule.getExamSessions() == null) {
            return 0.0;
        }
        Map<String, Integer> weights = constraintConfigService.getSoftWeightsMap();
        return softConstraintEvaluator.evaluate(schedule.getExamSessions(), weights).getTotalPenalty();
    }

    public SoftPenaltyReportDTO evaluateSoftReport(List<ExamSession> sessions) {
        return softConstraintEvaluator.evaluate(sessions, constraintConfigService.getSoftWeightsMap());
    }

    public List<BusyTimeDTO> loadAllBusyTimes() {
        return lecturerBusyTimeRepository.findAll().stream()
                .map(b -> BusyTimeDTO.builder()
                        .id(b.getId())
                        .teacherId(b.getTeacherId())
                        .busyDate(b.getBusyDate())
                        .busySlot(b.getBusySlot())
                        .reason(b.getReason())
                        .build())
                .toList();
    }
}
