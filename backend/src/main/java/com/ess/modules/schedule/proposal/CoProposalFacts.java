package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.schedule.entity.ExamSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

record CoProposalFacts(long sectionId, long directId, long departmentId, long revision, String actualClock) {
    CoProposalFacts(long sectionId,long directId,long departmentId,long revision) {
        this(sectionId,directId,departmentId,revision,"TEST_OR_HISTORICAL_FIXTURE");
    }
    void requireRoster(ExamSession session) {
        if (session.getExamSchedule() == null || !"DRAFT".equals(session.getExamSchedule().getStatus())
                || session.getExamSchedule().isLocked() || session.getSubject() == null
                || !SubjectPolicy.isPracticalOrOral(session.getSubject()) || session.getRoom() == null
                || session.getExamDate() == null || session.getInvigilators() == null
                || session.getInvigilators().size() != 2
                || session.getInvigilators().stream().anyMatch(i -> i == null || i.getId() == null || !i.isActive()
                    || !Objects.equals(i.getDepartmentId(), departmentId))
                || roster(session).size() != 2 || !roster(session).contains(directId)) {
            throw new BusinessException(409, "Ca TH/VĐ nháp chưa có đủ hai giám thị đúng bộ môn và giảng viên trực tiếp.");
        }
    }
    String fingerprint(ExamSession session) {
        requireRoster(session);
        String key = List.of(session.getExamSchedule().getId().toString(),
                session.getExamSchedule().getAcademicTerm(), session.getExamSchedule().getStatus(),
                String.valueOf(session.getExamSchedule().isLocked()), session.getId().toString(),
                session.getSubject().getId().toString(), session.getRoom().getId().toString(),
                session.getExamDate().toString(), Integer.toString(session.getTimeSlot()),
                Integer.toString(session.getDurationMinutes()), Long.toString(sectionId),
                Long.toString(directId), Long.toString(departmentId), Long.toString(revision), roster(session).toString(),
                Objects.toString(session.getStatus(),""), Objects.toString(session.getSubject().getExamFormat(),""),
                Objects.toString(session.getSubject().getFaculty(),""), Objects.toString(session.getSubject().getSpecialRoomRequirement(),""),
                Objects.toString(session.getRoom().getRoomType(),""), Integer.toString(session.getRoom().getCapacity()),
                Objects.toString(session.getExamSchedule().getStartDate(),""), Objects.toString(session.getExamSchedule().getEndDate(),""), actualClock)
                .stream().map(part->part.length()+":"+part).collect(java.util.stream.Collectors.joining());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
    static List<Long> roster(ExamSession session) {
        return session.getInvigilators().stream().map(Invigilator::getId).distinct().sorted().toList();
    }
}
