package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.ScheduleComparisonDTO;
import com.ess.modules.schedule.dto.SelectOfficialResultDTO;

import java.util.List;

public interface ScheduleComparisonService {

    ScheduleComparisonDTO compareSchedules(List<Long> scheduleIds);

    SelectOfficialResultDTO selectOfficialSchedule(Long scheduleId);
}
