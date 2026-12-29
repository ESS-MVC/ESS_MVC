package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;

/** HC-04: exact invigilator count, pinned by the parent schedule's durable policy version. */
public final class ExamStaffingPolicy {
    public static final int DEFAULT_PROCTORS = 2;
    public static final int DEFAULT_MCQ_PROCTORS = 1;
    public static final int CAMPUS_ONE_MCQ_POLICY = 2;
    public static final int CAMPUS_TWO_MCQ_POLICY = 3;
    public static final String UNSPECIFIED_FORMAT = "HC04_EXAM_FORMAT_UNSPECIFIED";
    public static final String SELECT_EXPLICIT_FORMAT = "Chọn hình thức thi cụ thể: Trắc nghiệm, Tự luận, Thực hành hoặc Vấn đáp.";

    private ExamStaffingPolicy() {
    }

    /** THEORY was the V8 default; do not classify it as either oral/written subtype by guessing. */
    public static boolean hasUnspecifiedFormat(Subject subject) {
        if (subject == null || SubjectPolicy.isPracticalOrOral(subject)) return false;
        String format = SubjectPolicy.parseExamFormat(subject.getExamFormat());
        return format == null || "THEORY".equals(format);
    }

    public static String unspecifiedFormatMessage(Subject subject) {
        return "[HC-04] Môn " + subject.getSubjectCode() + " chưa khai rõ hình thức thi. " + SELECT_EXPLICIT_FORMAT;
    }

    /** Null is the historical/default choice, never an implicit downgrade from an invalid value. */
    public static int normalizeMcqProctors(Integer value) {
        if (value == null) return DEFAULT_MCQ_PROCTORS;
        if (value == 1 || value == 2) return value;
        throw new BusinessException(400, "Số giám thị trắc nghiệm phải là 1 hoặc 2.");
    }

    public static boolean isSupportedPolicyVersion(int version) {
        return version == 1 || version == CAMPUS_ONE_MCQ_POLICY || version == CAMPUS_TWO_MCQ_POLICY;
    }

    public static int policyVersionForMcq(Integer mode) {
        return normalizeMcqProctors(mode) == 2 ? CAMPUS_TWO_MCQ_POLICY : CAMPUS_ONE_MCQ_POLICY;
    }

    /** Historical v1 and Campus v2 are MCQ1; only the explicit Campus v3 snapshot is MCQ2. */
    public static int mcqProctorsForPolicyVersion(int version) {
        if (!isSupportedPolicyVersion(version))
            throw new BusinessException(409, "Phiên bản chính sách phân công giám thị chưa được hỗ trợ: " + version);
        return version == CAMPUS_TWO_MCQ_POLICY ? 2 : DEFAULT_MCQ_PROCTORS;
    }

    public static int mcqProctorsForSchedule(ExamSchedule schedule) {
        return schedule == null ? DEFAULT_MCQ_PROCTORS : mcqProctorsForPolicyVersion(schedule.getPolicyVersion());
    }

    /** Retained for legacy and explicitly default-mode flows; use the snapshot for saved sessions. */
    public static int requiredProctors(Subject subject) {
        return requiredProctors(subject, DEFAULT_MCQ_PROCTORS);
    }

    public static int requiredProctors(Subject subject, int mcqProctors) {
        int mode = normalizeMcqProctors(mcqProctors);
        return subject != null && "MULTIPLE_CHOICE".equals(SubjectPolicy.parseExamFormat(subject.getExamFormat()))
                ? mode : DEFAULT_PROCTORS;
    }

    public static int requiredForSchedule(Subject subject, ExamSchedule schedule) {
        return requiredProctors(subject, mcqProctorsForSchedule(schedule));
    }

    public static int requiredForSession(ExamSession session) {
        if (session == null) return DEFAULT_PROCTORS;
        return requiredForSchedule(session.getSubject(), session.getExamSchedule());
    }
}
