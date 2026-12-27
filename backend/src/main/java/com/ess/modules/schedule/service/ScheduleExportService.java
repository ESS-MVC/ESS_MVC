package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.MasterScheduleExportFilter;

public interface ScheduleExportService {

    byte[] exportMasterScheduleExcel(Long scheduleId, MasterScheduleExportFilter filter);

    byte[] exportMasterSchedulePdf(Long scheduleId, MasterScheduleExportFilter filter);
}
