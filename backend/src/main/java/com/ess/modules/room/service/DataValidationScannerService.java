package com.ess.modules.room.service;

import com.ess.modules.room.dto.ValidationReportDTO;

public interface DataValidationScannerService {

    ValidationReportDTO validateAll();

    ValidationReportDTO getLatestValidationReport();

    /** Structural scan success does not assert feasibility for any exam term or scheduling scope. */
    static String describe(ValidationReportDTO report) {
        return report.isValid()
                ? "Dữ liệu đạt kiểm tra cấu trúc và toàn vẹn đầu vào. Cần kiểm tra khả năng sinh lịch riêng."
                : "Phát hiện " + report.getTotalErrors() + " lỗi dữ liệu đầu vào cần xử lý.";
    }
}
