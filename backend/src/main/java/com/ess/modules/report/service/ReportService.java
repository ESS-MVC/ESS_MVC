package com.ess.modules.report.service;

import com.ess.modules.report.dto.ReportOverviewDTO;

import java.time.LocalDate;

public interface ReportService {

    ReportOverviewDTO getOverview(Long scheduleId, String building, LocalDate fromDate, LocalDate toDate);
}
