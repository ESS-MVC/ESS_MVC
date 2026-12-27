package com.ess.modules.lecturer.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Truy vấn và tổng hợp lịch coi thi cá nhân của giảng viên. */
@Component
@RequiredArgsConstructor
public class DutyQueryService {

    private final InvigilatorRepository invigilatorRepository;
    private final ExamSessionRepository examSessionRepository;
    private final LecturerBusyTimeRepository busyTimeRepository;
    private final WithdrawRequestRepository withdrawRequestRepository;
    private final StudentRegistrationRepository studentRegistrationRepository;
    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private final DutyFilterMatcher filterMatcher;
    private final DutyAssembler dutyAssembler;

    public Invigilator findInvigilator(String teacherCode) {
        return invigilatorRepository.findByTeacherCode(DutyFormats.normalizeCode(teacherCode)).orElse(null);
    }

    public TeacherPortalSummaryDTO getSummary(String teacherCode) {
        Invigilator inv = findInvigilator(teacherCode);
        if (inv == null) {
            return TeacherPortalSummaryDTO.builder()
                    .teacherCode(teacherCode)
                    .fullName(teacherCode)
                    .maxDutySlots(8)
                    .assignedDutiesCount(0)
                    .busySlotsCount(0)
                    .pendingWithdrawalsCount(0)
                    .build();
        }

        int assigned = Math.toIntExact(examSessionRepository.findByInvigilatorId(inv.getId()).stream()
                .filter(s -> !dutyAssembler.isHiddenFromDuties(s))
                .count());
        int busyCount = busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(inv.getId()).size();
        int pendingCount = (int) (withdrawRequestRepository.countByTeacherIdAndStatus(inv.getId(), "PENDING")
                + withdrawRequestRepository.countByTeacherIdAndStatus(inv.getId(), "PENDING_PEER"));

        return TeacherPortalSummaryDTO.builder()
                .teacherId(inv.getId())
                .teacherCode(inv.getTeacherCode())
                .fullName(inv.getFullName())
                .maxDutySlots(inv.getMaxDutySlots())
                .assignedDutiesCount(assigned)
                .busySlotsCount(busyCount)
                .pendingWithdrawalsCount(pendingCount)
                .build();
    }

    public List<TeacherDutyDTO> loadDuties(Invigilator inv, TeacherDutyFilter filter) {
        TeacherDutyFilter effectiveFilter =
                filter != null ? filter : TeacherDutyFilter.all();
        LocalDate exactDate = DutyFormats.parseIsoDate(effectiveFilter.date());
        LocalDate today = LocalDate.now();
        String rawRange = filterMatcher.normalizeText(effectiveFilter.range());
        String normalizedRange = rawRange != null ? rawRange : "ALL";

        List<ExamSession> sessions = examSessionRepository.findByInvigilatorId(inv.getId()).stream()
                .filter(s -> !dutyAssembler.isHiddenFromDuties(s))
                .filter(s -> filterMatcher.matches(s, effectiveFilter, exactDate, normalizedRange, today))
                .toList();

        Map<Long, Integer> studentCountBySession = loadStudentCounts(sessions);
        Map<Long, Map<Integer, ExamSlotConfig>> slotConfigsBySchedule = new HashMap<>();

        return sessions.stream()
                .map(s -> {
                    ExamSchedule schedule = s.getExamSchedule();
                    Long scheduleId = schedule != null ? schedule.getId() : null;
                    Map<Integer, ExamSlotConfig> slotConfigs = slotConfigsBySchedule.computeIfAbsent(
                            scheduleId,
                            key -> ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule));
                    return dutyAssembler.toDto(
                            s,
                            inv.getId(),
                            slotConfigs,
                            studentCountBySession.getOrDefault(s.getId(), 0)
                    );
                })
                .sorted(Comparator
                        .comparing(TeacherDutyDTO::getExamDate, Comparator.nullsLast(String::compareTo))
                        .thenComparingInt(TeacherDutyDTO::getTimeSlot))
                .toList();
    }

    private Map<Long, Integer> loadStudentCounts(List<ExamSession> sessions) {
        List<Long> sessionIds = sessions.stream()
                .map(ExamSession::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (sessionIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> counts = new HashMap<>();
        for (Object[] row : studentRegistrationRepository.countByExamSessionIdIn(sessionIds)) {
            if (row != null && row.length >= 2 && row[0] != null) {
                long count = row[1] instanceof Number number ? number.longValue() : 0L;
                counts.put((Long) row[0], (int) count);
            }
        }
        return counts;
    }
}
