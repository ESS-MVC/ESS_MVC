package com.ess.modules.lecturer.service;

import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Kiểm tra điều kiện ứng viên thay thế (HC-05/HC-06/HC-07) và dựng danh sách
 * gợi ý.
 * Dùng chung cho portal giảng viên và màn hình xét duyệt của Khảo thí.
 */
@Service
@RequiredArgsConstructor
public class ReplacementCandidateService {

    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final WithdrawRequestRepository withdrawRequestRepository;
    private final LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private final FacultyNameResolver facultyNameResolver;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    private Hc07DepartmentPolicy hc07 = new Hc07DepartmentPolicy();

    @Autowired
    public void setHc07DepartmentPolicy(Hc07DepartmentPolicy hc07) {
        this.hc07 = hc07;
    }

    public List<EligibleReplacementOptionDTO> getSwapCandidates(String teacherCode, Long sessionId) {
        Invigilator current = invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode))
                .orElse(null);
        ExamSession session = sessionId != null ? examSessionRepository.findById(sessionId).orElse(null) : null;
        if (sessionId != null && (session == null || current == null)) return List.of();
        if (!WithdrawalSectionPolicy.mayWithdraw(session, current != null ? current.getId() : null, sectionMutation)) return List.of();
        Long scheduleId = session != null && session.getExamSchedule() != null
                ? session.getExamSchedule().getId()
                : null;

        return invigilatorRepository.findAll().stream()
                .filter(Invigilator::isActive)
                .filter(i -> current == null || !Objects.equals(i.getId(), current.getId()))
                // A targeted replacement must identify the original member and its prospective roster.
                .filter(i -> session == null || (current != null && isEligibleForSession(i, session, current)))
                .map(i -> EligibleReplacementOptionDTO.builder()
                        .id(i.getId())
                        .teacherCode(i.getTeacherCode())
                        .fullName(i.getFullName())
                        .facultyName(facultyNameResolver.resolve(i.getFacultyId()))
                        .currentDutyCount((int) countDuties(i.getId(), scheduleId))
                        .build())
                .sorted(Comparator.comparing(EligibleReplacementOptionDTO::getFullName,
                        Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    public List<EligibleReplacementOptionDTO> getEligibleReplacements(Long requestId) {
        WithdrawRequest req = withdrawRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn xin rút ca với ID: " + requestId));
        if (!"PENDING".equalsIgnoreCase(req.getStatus())
                || !WithdrawalApprovalService.hasConsistentNominationConsent(req)) {
            return List.of();
        }
        ExamSession session = examSessionRepository.findById(req.getSessionId())
                .orElseThrow(
                        () -> new ResourceNotFoundException("Không tìm thấy ca thi với ID: " + req.getSessionId()));
        Invigilator original = invigilatorRepository.findById(req.getTeacherId()).orElse(null);

        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        if (!WithdrawalSectionPolicy.mayWithdraw(session, req.getTeacherId(), sectionMutation)) return List.of();
        List<EligibleReplacementOptionDTO> options = new ArrayList<>();
        for (Invigilator candidate : invigilatorRepository.findAll()) {
            if (Objects.equals(candidate.getId(), req.getTeacherId())) {
                continue;
            }
            if (req.getProposedSubstituteId() != null
                    && !Objects.equals(req.getProposedSubstituteId(), candidate.getId())) {
                continue;
            }
            long currentDuties = countDuties(candidate.getId(), scheduleId);
            if (!isAvailableForSession(candidate, session, original, currentDuties)
                    || !matchesSubjectPolicy(session, candidate, original, req.getTeacherId())) {
                continue;
            }
            options.add(EligibleReplacementOptionDTO.builder()
                    .id(candidate.getId())
                    .teacherCode(candidate.getTeacherCode())
                    .fullName(candidate.getFullName())
                    .currentDutyCount((int) currentDuties)
                    .build());
        }
        options.sort(Comparator.comparingInt(EligibleReplacementOptionDTO::getCurrentDutyCount));
        return options;
    }

    /**
     * ESS-178: điều kiện khả dụng (rảnh/định mức/trùng ca PUBLISHED) trước khi áp
     * policy khoa-bộ môn.
     */
    public boolean isEligibleForSession(Invigilator candidate, ExamSession session, Invigilator original) {
        if (candidate == null || candidate.getId() == null || !candidate.isActive()) {
            return false;
        }
        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        if (!WithdrawalSectionPolicy.mayWithdraw(session, original != null ? original.getId() : null, sectionMutation)) return false;
        long currentCount = countDuties(candidate.getId(), scheduleId);
        return isAvailableForSession(candidate, session, original, currentCount)
                && matchesSubjectPolicy(session, candidate, original, original != null ? original.getId() : null);
    }

    public boolean isAvailableForSession(Invigilator candidate, ExamSession session, Invigilator original) {
        if (candidate == null || !candidate.isActive()) {
            return false;
        }
        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        return isAvailableForSession(candidate, session, original, countDuties(candidate.getId(), scheduleId));
    }

    private boolean isAvailableForSession(Invigilator candidate, ExamSession session, Invigilator original,
            long currentCount) {
        if (candidate == null || candidate.getId() == null || !candidate.isActive()) {
            return false;
        }
        if (isInSession(candidate, session)) {
            return false;
        }
        if (candidate.getMaxDutySlots() > 0 && currentCount >= candidate.getMaxDutySlots()) {
            return false;
        }
        if (session.getExamDate() != null) {
            List<ExamSession> existing = examSessionRepository.findByInvigilatorId(candidate.getId());
            boolean overlaps;
            try {
                var relevant = existing == null ? List.<ExamSession>of() : existing.stream()
                        .filter(s -> !Objects.equals(s.getId(), session.getId())
                            && (isSameSchedule(s, session) || isEffectiveSchedule(s))).toList();
                boolean campus = sectionMutation != null
                        && com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(session.getExamSchedule());
                if(campus) {
                    if(!sectionMutation.enabled()) return false;
                    overlaps = relevant.stream()
                            .filter(s->s.getExamDate()==null || Math.abs(java.time.temporal.ChronoUnit.DAYS.between(session.getExamDate(),s.getExamDate()))<=1)
                            .anyMatch(s->sectionMutation.replacementIntervalsOverlap(session,s));
                } else {
                    overlaps=relevant.stream().anyMatch(s -> session.getExamDate().equals(s.getExamDate())
                            && session.getTimeSlot() == s.getTimeSlot());
                }
            } catch (com.ess.common.exception.BusinessException unresolvedClock) {
                return false; // no eligible claim without precise clock evidence
            }
            if (overlaps) {
                return false;
            }
            List<LecturerBusyTime> busyTimes = lecturerBusyTimeRepository
                    .findByTeacherIdOrderByBusyDateAscBusySlotAsc(candidate.getId());
            boolean isBusy = busyTimes != null && busyTimes.stream()
                    .anyMatch(b -> session.getExamDate().equals(b.getBusyDate())
                            && session.getTimeSlot() == b.getBusySlot());
            if (isBusy) {
                return false;
            }
        }
        return true;
    }

    private boolean isSameSchedule(ExamSession other, ExamSession target) {
        ExamSchedule targetSchedule = target.getExamSchedule();
        ExamSchedule otherSchedule = other.getExamSchedule();
        return targetSchedule != null && targetSchedule.getId() != null && otherSchedule != null
                && Objects.equals(targetSchedule.getId(), otherSchedule.getId());
    }

    private boolean isEffectiveSchedule(ExamSession session) {
        ExamSchedule schedule = session.getExamSchedule();
        // HC-05: LOCKED/ADJUSTED vẫn là lịch hiệu lực để chống trùng ca.
        return schedule == null || schedule.getStatus() == null
                || "PUBLISHED".equalsIgnoreCase(schedule.getStatus())
                || "LOCKED".equalsIgnoreCase(schedule.getStatus())
                || "ADJUSTED".equalsIgnoreCase(schedule.getStatus());
    }

    private boolean matchesSubjectPolicy(
            ExamSession session,
            Invigilator candidate,
            Invigilator original,
            Long leavingInvigilatorId) {
        if (original == null) {
            // Thiếu invigilator gốc thì không được mặc định qua HC-06/HC-07.
            return false;
        }
        return SubjectPolicy.matchesFacultyForSubject(session.getSubject(), candidate, original)
                && matchesResponsibleDepartment(session, candidate, leavingInvigilatorId)
                && session.getInvigilators().stream()
                    .filter(peer -> !Objects.equals(peer.getId(), leavingInvigilatorId))
                    .allMatch(peer -> SubjectPolicy.matchesResponsibleFaculty(session.getSubject(), peer));
    }

    private boolean matchesResponsibleDepartment(ExamSession session, Invigilator candidate, Long leavingId) {
        if (!WithdrawalRosterPolicy.hasRequiredRoster(session)) return false;
        if (leavingId != null && session.getInvigilators().stream()
                .noneMatch(invigilator -> Objects.equals(invigilator.getId(), leavingId))) return false;
        var requirement = hc07.resolve(session.getSubject());
        return requirement.matches(candidate) && (!requirement.applies() || session.getInvigilators().stream()
                        .filter(peer -> !Objects.equals(peer.getId(), leavingId))
                        .allMatch(peer -> requirement.matchesPair(candidate, peer)));
    }

    private boolean isInSession(Invigilator candidate, ExamSession session) {
        return session.getInvigilators() != null && session.getInvigilators().stream()
                .filter(Objects::nonNull).anyMatch(i -> Objects.equals(i.getId(), candidate.getId()));
    }

    long countDuties(Long invigilatorId, Long scheduleId) {
        if (invigilatorId == null) {
            return 0L;
        }
        if (scheduleId != null) {
            return examSessionRepository.countByExamScheduleIdAndInvigilatorId(scheduleId, invigilatorId);
        }
        return examSessionRepository.countByInvigilatorId(invigilatorId);
    }
}
