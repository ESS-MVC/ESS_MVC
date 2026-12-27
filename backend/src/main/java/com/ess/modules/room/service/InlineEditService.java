package com.ess.modules.room.service;

import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.schedule.dto.InlineEditDTO;

public interface InlineEditService {

    DataScanReportDTO scanMasterData();

    InlineEditResultDTO applyInlineEdit(InlineEditDTO payload);

    ConfirmCleanResponseDTO confirmClean();
}
