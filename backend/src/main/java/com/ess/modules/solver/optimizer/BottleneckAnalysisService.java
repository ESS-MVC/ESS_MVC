package com.ess.modules.solver.optimizer;

import com.ess.modules.schedule.dto.ScheduleRequestDTO;

import java.util.List;

public interface BottleneckAnalysisService {

    String SEVERITY_ERROR = "ERROR";
    String SEVERITY_WARNING = "WARNING";
    String SECURITY_SPLIT_SHIFT_WARNING =
            "Cần chuẩn bị các mã đề thi khác nhau giữa các ca thi để đảm bảo tính bảo mật";

    List<BottleneckItemDTO> analyzeBottlenecks(ScheduleRequestDTO req);

    List<BottleneckItemDTO> analyzeBottlenecksForSchedule(Long scheduleId);

    boolean hasInfeasibleBottlenecks(List<BottleneckItemDTO> bottlenecks);
}
