package com.ess.modules.student.service.impl;

import com.ess.modules.lecturer.service.SubjectPolicy;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Định dạng hiển thị dùng chung cho lịch thi cá nhân (màn hình, Excel, PDF). */
public final class StudentExamFormatPresenter {

    private static final DateTimeFormatter VN_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public static final String EXAM_NOTE =
            "Yêu cầu: Sinh viên khi đi thi cần phải mang theo thẻ sinh viên hoặc căn cước công dân.";

    private StudentExamFormatPresenter() {
    }

    public static String formatVnDate(String isoDate) {
        if (isoDate == null || isoDate.isBlank()) {
            return "";
        }
        try {
            return LocalDate.parse(isoDate).format(VN_DATE_FORMATTER);
        } catch (RuntimeException e) {
            return isoDate;
        }
    }

    public static String formatStatusLabel(String status) {
        if (status == null) {
            return "Chưa hoàn thiện";
        }
        return switch (status.toUpperCase(java.util.Locale.ROOT)) {
            case "APPROVED", "PUBLISHED", "LOCKED", "CONFIRMED" -> "Đã xác nhận";
            case "ADJUSTED", "MODIFIED" -> "Đã điều chỉnh";
            default -> "Chưa hoàn thiện";
        };
    }

    public static String formatExamFormat(String format) {
        return SubjectPolicy.displayExamFormat(format);
    }

    public static String nullToEmpty(String value) {
        return value != null ? value : "";
    }
}
