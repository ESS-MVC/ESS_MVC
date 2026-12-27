package com.ess.modules.constraint.service;

import com.ess.modules.constraint.dto.ExamTimeframeConfigDTO;
import com.ess.modules.constraint.dto.TimeframeCapacityResponseDTO;

public interface ExamTimeframeService {
    TimeframeCapacityResponseDTO getCurrentTimeframe();
    TimeframeCapacityResponseDTO saveTimeframe(ExamTimeframeConfigDTO request);
}