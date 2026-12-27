package com.ess.modules.report.service;

import java.time.LocalDate;

public interface ReportExportService {

    byte[] exportToExcel(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate);

    byte[] exportToPdf(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate);
}
