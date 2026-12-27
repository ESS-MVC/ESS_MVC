package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.service.ExamBusyTimeSnapshot;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.optimizer.SolverDraftScope;
import com.ess.modules.solver.repository.SolverJobRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Revalidates a locked candidate without writing state; caller owns the publication transaction. */
@Component
final class SchedulePublicationChecks {

    private final ExamSessionRepository examSessionRepository;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;

    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private final HardConstraintValidator hardConstraintValidator;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final SolverJobRepository solverJobRepository;
    private final StudentEnrollmentRepository studentEnrollmentRepository;
    private final SolverDraftScope solverDraftScope;

    SchedulePublicationChecks(ExamSessionRepository sessions, ExamTimeframeConfigRepository timeframe,
            HardConstraintValidator hardConstraints, LecturerBusyTimeRepository busyTimes,
            SolverJobRepository jobs, StudentEnrollmentRepository enrollments, @Lazy SolverDraftScope solverDraftScope) {
        this.examSessionRepository = sessions;
        this.examTimeframeConfigRepository = timeframe;
        this.hardConstraintValidator = hardConstraints;
        this.lecturerBusyTimeRepository = busyTimes;
        this.solverJobRepository = jobs;
        this.studentEnrollmentRepository = enrollments;
        this.solverDraftScope = solverDraftScope;
    }

    void requirePublishable(Long scheduleId, ExamSchedule schedule) {
        if (sectionMutation != null)
            com.ess.modules.solver.optimizer.SectionScheduleGuard.requireCampusWrite(schedule);
        if (examSessionRepository != null) {
            List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId);
            if (sessions.isEmpty()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                        "Không thể công bố lịch thi chưa có ca thi nào (0 ca thi).");
            }
            requireActivePublicationResources(sessions);
            if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(schedule)) {
                if (sectionMutation == null || !sectionMutation.enabled())
                    throw new BusinessException(HttpStatus.CONFLICT.value(), "Chưa kích hoạt guard công bố V2.");
                // One official per term; a scoped draft cannot publish an incomplete term.
                sectionMutation.verifyCandidate(schedule,sessions,true);
            }
            // Verify the physical seats independently of the solver's configurable checks.
            var assignments = PublicationEnrollmentCoverage.verifyPlacement(sessions);
            if (solverJobRepository != null) {
                boolean linkedInfeasibleJob = solverJobRepository.findAll().stream()
                        .anyMatch(j -> java.util.Objects.equals(j.getScheduleId(), scheduleId)
                                && ("INFEASIBLE".equalsIgnoreCase(j.getStatus())
                                        || "FAILED".equalsIgnoreCase(j.getStatus())
                                        || j.getHardViolations() > 0));
                if (linkedInfeasibleJob) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Không thể công bố phương án lịch thi chưa xếp đủ môn hoặc còn lỗi từ Solver (INFEASIBLE).");
                }
            }
            if (hardConstraintValidator != null) {
                var busyTimes = ExamBusyTimeSnapshot.read(lecturerBusyTimeRepository);
                List<Conflict> hardConflicts = hardConstraintValidator.validateAll9HardConstraints(sessions, busyTimes,
                        true);
                if (!hardConflicts.isEmpty()) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "Không thể công bố lịch thi do vẫn còn " + hardConflicts.size()
                                    + " vi phạm ràng buộc cứng: " + hardConflicts.get(0).getDescription());
                }
            }
            var startDate = schedule.getStartDate();
            var endDate = schedule.getEndDate();
            if (startDate != null && endDate != null) {
                var outsideDate = sessions.stream()
                        .map(ExamSession::getExamDate)
                        .filter(date -> date != null && (date.isBefore(startDate) || date.isAfter(endDate)))
                        .findFirst()
                        .orElse(null);
                if (outsideDate != null) {
                    throw new BusinessException(HttpStatus.CONFLICT.value(),
                            "[HC-09] Ngày thi " + outsideDate + " nằm ngoài khoảng thời gian của lịch thi ("
                                    + startDate + " -> " + endDate + ").");
                }
            }

            if (examTimeframeConfigRepository != null && !sessions.isEmpty()) {
                var timeframe = examTimeframeConfigRepository.findTopByOrderByIdDesc().orElse(null);
                for (ExamSession session : sessions) {
                    var placementConflicts = ConfiguredExamPlacement.conflicts(timeframe, session.getId(),
                            session.getExamDate(), session.getTimeSlot(), ConfiguredExamPlacement.requiredDuration(session));
                    if (!placementConflicts.isEmpty()) {
                        throw new BusinessException(HttpStatus.CONFLICT.value(),
                                "Không thể công bố lịch thi: " + placementConflicts.getFirst().getDescription());
                    }
                }
            }

            // Đối chiếu lại phạm vi sinh viên đủ điều kiện & môn học của học kỳ để chặn
            // công bố lịch bị xóa thiếu ca/môn (ESS-48/42)
            if (studentEnrollmentRepository != null && schedule.getAcademicTerm() != null
                    && !schedule.getAcademicTerm().isBlank()) {
                String term = schedule.getAcademicTerm().trim();
                Set<String> requestedScope = parseRequestedSubjectCodes(schedule.getRequestedSubjectCodes());
                if (requestedScope.isEmpty() && solverDraftScope != null) {
                    requestedScope = solverDraftScope.getRequestedSubjectCodes(scheduleId);
                }
                assignments.requireComplete(term, requestedScope, studentEnrollmentRepository.findAll());
            }
        }
    }

    private static void requireActivePublicationResources(List<ExamSession> sessions) {
        for (ExamSession session : sessions) {
            var room = session.getRoom();
            if (room != null && !room.isActive()) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Phòng thi " + room.getRoomCode() + " không còn hoạt động; chưa thể công bố lịch thi.");
            }
            var invigilators = session.getInvigilators();
            if (invigilators != null && invigilators.stream().anyMatch(invigilator ->
                    invigilator != null && !invigilator.isActive())) {
                throw new BusinessException(HttpStatus.CONFLICT.value(),
                        "Ca thi #" + session.getId() + " có giám thị không còn hoạt động; chưa thể công bố lịch thi.");
            }
        }
    }

    private Set<String> parseRequestedSubjectCodes(String rawCodes) {
        if (rawCodes == null || rawCodes.isBlank()) {
            return Collections.emptySet();
        }
        Set<String> codes = new java.util.LinkedHashSet<>();
        for (String token : rawCodes.split(",")) {
            if (token != null && !token.isBlank()) {
                codes.add(token.trim().toUpperCase(Locale.ROOT));
            }
        }
        return codes;
    }
}
