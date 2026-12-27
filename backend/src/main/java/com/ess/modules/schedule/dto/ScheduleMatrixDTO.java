package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleMatrixDTO {
    private Long scheduleId;
    private String academicTerm;
    private String status;
    private boolean locked;
    private List<MatrixSlotDTO> slots;
    private List<MatrixRoomDTO> rooms;
    private List<MatrixSessionDTO> sessions;
}
