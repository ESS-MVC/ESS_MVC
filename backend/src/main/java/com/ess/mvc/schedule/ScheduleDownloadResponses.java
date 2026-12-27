package com.ess.mvc.schedule;

import com.ess.common.exception.BusinessException;
import org.springframework.http.*;
import java.util.Locale;

/** Presentation-only file response, shared by schedule and report views. */
public final class ScheduleDownloadResponses {
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private ScheduleDownloadResponses() {}

    public static boolean pdf(String format) {
        return switch (format == null ? "" : format.strip().toLowerCase(Locale.ROOT)) {
            case "pdf" -> true;
            case "xlsx", "excel", "" -> false;
            default -> throw new BusinessException("Chỉ hỗ trợ định dạng PDF hoặc XLSX.");
        };
    }

    public static ResponseEntity<byte[]> download(byte[] data, String filename, boolean pdf) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename + (pdf ? ".pdf" : ".xlsx")).build().toString())
                .cacheControl(CacheControl.noStore())
                .contentType(pdf ? MediaType.APPLICATION_PDF : XLSX).body(data);
    }
}
