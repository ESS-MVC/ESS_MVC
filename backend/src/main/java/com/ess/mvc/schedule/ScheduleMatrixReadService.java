package com.ess.mvc.schedule;

import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

/** Read-only presentation lookup. Authoritative move locking/validation stays in ExamScheduleService. */
@Service
@RequiredArgsConstructor
public class ScheduleMatrixReadService {
    private final ExamSessionRepository sessions;
    private final SubjectRepository subjects;

    public boolean belongsTo(Long scheduleId, Long sessionId) {
        return sessionId != null && sessions.findScheduleIdBySessionId(sessionId).filter(scheduleId::equals).isPresent();
    }

    public Map<Long, Subject> subjectsById(Collection<Long> ids) {
        Map<Long, Subject> result = new HashMap<>();
        subjects.findAllById(ids).forEach(subject -> result.put(subject.getId(), subject));
        return result;
    }
}
