package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Xuất lịch coi thi cá nhân ra tệp .ics để đồng bộ Google/Apple Calendar. */
@Component
public class DutyIcsExporter {

    private static final DateTimeFormatter ICS_LOCAL_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final DateTimeFormatter ICS_UTC_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final String ICS_TIMEZONE = "Asia/Ho_Chi_Minh";

    public byte[] export(List<TeacherDutyDTO> duties) {
        StringBuilder ics = new StringBuilder();
        ics.append("BEGIN:VCALENDAR\r\n")
                .append("VERSION:2.0\r\n")
                .append("PRODID:-//ESS//Teacher Duty Schedule//VI\r\n")
                .append("CALSCALE:GREGORIAN\r\n")
                .append("METHOD:PUBLISH\r\n");

        String dtStamp = LocalDateTime.now(UTC).format(ICS_UTC_FORMATTER);
        for (TeacherDutyDTO duty : duties) {
            LocalDate examDate = DutyFormats.parseIsoDate(duty.getExamDate());
            LocalTime start = DutyFormats.parseTime(duty.getStartTime());
            LocalTime end = DutyFormats.parseTime(duty.getEndTime());
            if (examDate == null || start == null || end == null) {
                continue;
            }
            ics.append("BEGIN:VEVENT\r\n")
                    .append("UID:ess-duty-").append(duty.getSessionId()).append("@ess.local\r\n")
                    .append("DTSTAMP:").append(dtStamp).append("\r\n")
                    .append("DTSTART;TZID=").append(ICS_TIMEZONE).append(':')
                    .append(LocalDateTime.of(examDate, start).format(ICS_LOCAL_FORMATTER)).append("\r\n")
                    .append("DTEND;TZID=").append(ICS_TIMEZONE).append(':')
                    .append(LocalDateTime.of(examDate, end).format(ICS_LOCAL_FORMATTER)).append("\r\n")
                    .append("SUMMARY:").append(escapeIcs("Coi thi "
                            + DutyFormats.nullToEmpty(duty.getSubjectCode())
                            + " - " + DutyFormats.nullToEmpty(duty.getSubjectName()))).append("\r\n")
                    .append("LOCATION:").append(escapeIcs(
                            DutyFormats.joinContact(duty.getRoomCode(), duty.getBuilding()))).append("\r\n")
                    .append("DESCRIPTION:").append(escapeIcs(buildDescription(duty))).append("\r\n")
                    .append("STATUS:CONFIRMED\r\n")
                    .append("END:VEVENT\r\n");
        }
        ics.append("END:VCALENDAR\r\n");
        return ics.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String buildDescription(TeacherDutyDTO duty) {
        StringBuilder description = new StringBuilder();
        description.append("Mã HP: ").append(DutyFormats.nullToEmpty(duty.getSubjectCode()));
        if (duty.getStudentCount() > 0) {
            description.append("\nSố lượng SV: ").append(duty.getStudentCount());
        }
        if (duty.getCoProctorName() != null && !duty.getCoProctorName().isBlank()) {
            description.append("\nCán bộ cùng coi: ").append(DutyFormats.formatCoProctor(duty));
        }
        description.append("\nTrạng thái: ").append(DutyFormats.nullToEmpty(duty.getStatusLabel()));
        return description.toString();
    }

    private String escapeIcs(String value) {
        if (value == null) return "";
        return value
                .replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n");
    }
}
