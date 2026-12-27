package com.ess.modules.lecturer.service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Các hàm định dạng/chuyển đổi dùng chung cho nghiệp vụ lịch coi thi (ESS-54).
 * Không chứa logic nghiệp vụ hay truy cập dữ liệu.
 */
final class DutyFormats {

    static final DateTimeFormatter VN_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    private DutyFormats() {
    }

    static String normalizeCode(String code) {
        return code != null ? code.trim().toUpperCase(Locale.ROOT) : "";
    }

    static String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    static String joinContact(String first, String second) {
        if (first == null || first.isBlank()) {
            return second != null ? second : "";
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return first + " - " + second;
    }

    static LocalDate parseIsoDate(String date) {
        if (date == null || date.isBlank()) return null;
        try {
            return LocalDate.parse(date.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    static LocalTime parseTime(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalTime.parse(value.trim(), TIME_FORMATTER);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String formatVnDate(String isoDate) {
        if (isoDate == null || isoDate.isBlank()) return "";
        try {
            return LocalDate.parse(isoDate).format(VN_DATE_FORMATTER);
        } catch (RuntimeException e) {
            return isoDate;
        }
    }

    static String joinCoProctorNames(com.ess.modules.lecturer.dto.TeacherDutyDTO duty) {
        if (duty.getCoProctors() != null && !duty.getCoProctors().isEmpty()) {
            return String.join("; ", duty.getCoProctors().stream()
                    .map(com.ess.modules.lecturer.dto.TeacherDutyDTO.CoProctor::getFullName)
                    .filter(name -> name != null && !name.isBlank())
                    .toList());
        }
        return nullToEmpty(duty.getCoProctorName());
    }

    static String formatCoProctor(com.ess.modules.lecturer.dto.TeacherDutyDTO duty) {
        if (duty.getCoProctors() != null && !duty.getCoProctors().isEmpty()) {
            List<String> lines = duty.getCoProctors().stream()
                    .map(DutyFormats::formatCoProctorLine)
                    .toList();
            return String.join("; ", lines);
        }
        if (duty.getCoProctorName() == null || duty.getCoProctorName().isBlank()) {
            return "";
        }
        return duty.getCoProctorName();
    }

    private static String formatCoProctorLine(com.ess.modules.lecturer.dto.TeacherDutyDTO.CoProctor coProctor) {
        StringBuilder builder = new StringBuilder(nullToEmpty(coProctor.getFullName()));
        if (coProctor.getTeacherCode() != null && !coProctor.getTeacherCode().isBlank()) {
            builder.append(" (").append(coProctor.getTeacherCode()).append(')');
        }
        if (coProctor.getDepartment() != null && !coProctor.getDepartment().isBlank()) {
            builder.append(" - ").append(coProctor.getDepartment());
        }
        if (coProctor.getPhone() != null && !coProctor.getPhone().isBlank()) {
            builder.append(" - ").append(coProctor.getPhone());
        }
        if (coProctor.getEmail() != null && !coProctor.getEmail().isBlank()) {
            builder.append(" - ").append(coProctor.getEmail());
        }
        return builder.toString();
    }
}
