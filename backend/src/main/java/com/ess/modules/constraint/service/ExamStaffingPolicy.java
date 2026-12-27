package com.ess.modules.constraint.service;

import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.student.entity.Subject;

/** HC-04: one invigilator for an explicit multiple-choice exam, two otherwise. */
public final class ExamStaffingPolicy {
    public static final int DEFAULT_PROCTORS = 2;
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

    public static int requiredProctors(Subject subject) {
        if (subject != null && "MULTIPLE_CHOICE".equals(SubjectPolicy.parseExamFormat(subject.getExamFormat()))) {
            return 1;
        }
        return DEFAULT_PROCTORS;
    }
}
