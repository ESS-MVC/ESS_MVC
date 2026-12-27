package com.ess.modules.student.service.impl;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.service.ExamSlotTimeResolver;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.service.StudentScheduleCache;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Truy vấn và cache lịch thi đã công bố của một sinh viên (NFR-S04). */
@Service
@RequiredArgsConstructor
public class StudentExamScheduleQueryService {

    private final StudentRegistrationRepository registrationRepository;
    private final StudentEnrollmentRepository enrollmentRepository;
    @SuppressWarnings("unused")
    private final ExamScheduleRepository examScheduleRepository;
    private final ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private final StudentScheduleCache scheduleCache;
    private final StudentExamMapper examMapper;
    private final StudentExamFilter examFilter;
    private final StudentExamSemesterResolver semesterResolver;

    public List<StudentPersonalExamDTO> getMyExamSchedule(String mssv) {
        return getMyExamSchedule(mssv, null, null, null, null, null, null, null);
    }

    public List<StudentPersonalExamDTO> getMyExamSchedule(
            String mssv,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    ) {
        if (mssv == null || mssv.isBlank()) {
            return List.of();
        }
        String code = mssv.trim();
        String cacheKey = examFilter.buildCacheKey(code, semester, batch, date, slot, subject, room, faculty);
        return scheduleCache.getOrCompute(cacheKey, () ->
                loadExamSchedule(code, semester, batch, date, slot, subject, room, faculty));
    }

    private List<StudentPersonalExamDTO> loadExamSchedule(
            String code,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    ) {
        Map<String, Map<String, EnrollmentType>> enrollmentTypesByTerm = loadEnrollmentTypesByTerm(code);
        List<StudentRegistration> registrations = registrationRepository.findWithInvigilatorsByMssv(code);
        Map<Long, Integer> studentCountBySession = loadStudentCounts(registrations);
        Map<Long, Map<Integer, ExamSlotConfig>> slotConfigsBySchedule = new HashMap<>();

        List<StudentPersonalExamDTO> exams = new ArrayList<>();
        for (StudentRegistration reg : registrations) {
            ExamSession session = reg.getExamSession();
            if (session == null
                    || StudentExamScheduleVisibility.isHiddenFromStudent(session.getExamSchedule())) {
                continue;
            }
            ExamSchedule schedule = session.getExamSchedule();
            Long scheduleId = schedule != null ? schedule.getId() : null;
            Map<Integer, ExamSlotConfig> slotConfigs = slotConfigsBySchedule.computeIfAbsent(
                    scheduleId,
                    key -> ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule));
            exams.add(examMapper.toPersonalExamDTO(
                    reg,
                    enrollmentTypesByTerm.getOrDefault(termKey(schedule != null ? schedule.getAcademicTerm() : null), Map.of()),
                    slotConfigs,
                    studentCountBySession.getOrDefault(session.getId(), 0)
            ));
        }

        String effectiveSemester = examFilter.normalizeFilter(semester);
        if (effectiveSemester == null) {
            effectiveSemester = semesterResolver.resolveCurrentSemester(exams);
        }
        return examFilter.apply(exams, effectiveSemester, batch, date, slot, subject, room, faculty);
    }

    private Map<Long, Integer> loadStudentCounts(List<StudentRegistration> registrations) {
        List<Long> sessionIds = registrations.stream()
                .map(StudentRegistration::getExamSession)
                .filter(Objects::nonNull)
                .filter(session -> !StudentExamScheduleVisibility.isHiddenFromStudent(session.getExamSchedule()))
                .map(ExamSession::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (sessionIds.isEmpty()) {
            return Map.of();
        }

        Map<Long, Integer> counts = new HashMap<>();
        for (Object[] row : registrationRepository.countByExamSessionIdIn(sessionIds)) {
            if (row != null && row.length >= 2 && row[0] instanceof Number sessionId) {
                long count = row[1] instanceof Number number ? number.longValue() : 0L;
                counts.put(sessionId.longValue(), (int) count);
            }
        }
        return counts;
    }

    private Map<String, Map<String, EnrollmentType>> loadEnrollmentTypesByTerm(String mssv) {
        Map<String, Map<String, EnrollmentType>> byTerm = new HashMap<>();
        List<StudentEnrollment> enrollments = enrollmentRepository.findByStudentCode(mssv);
        if (enrollments != null) {
            for (StudentEnrollment enrollment : enrollments) {
                if (enrollment.getSubjectCode() != null && enrollment.getEnrollmentType() != null) {
                    byTerm.computeIfAbsent(termKey(enrollment.getSemesterId()), ignored -> new HashMap<>())
                            .put(enrollment.getSubjectCode().trim().toUpperCase(Locale.ROOT),
                                    enrollment.getEnrollmentType());
                }
            }
        }
        return byTerm;
    }

    // Legacy rows lacking a term remain in a separate bucket; never borrow a type from another term.
    private static String termKey(String term) {
        return term == null ? "" : term.trim().toUpperCase(Locale.ROOT);
    }
}
