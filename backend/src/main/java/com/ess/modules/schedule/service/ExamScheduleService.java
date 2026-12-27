package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.dto.DragDropResultDTO;
import com.ess.modules.schedule.dto.ScheduleMatrixDTO;
import com.ess.modules.schedule.dto.ScheduleSummaryDTO;

import java.util.List;

public interface ExamScheduleService {

    List<ScheduleSummaryDTO> listSchedules();

    ScheduleMatrixDTO getScheduleMatrix(Long scheduleId);

    DragDropResultDTO moveSession(DragDropDTO request);

    void deleteSession(Long scheduleId, Long sessionId);
}
