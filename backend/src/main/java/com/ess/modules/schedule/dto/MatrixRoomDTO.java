package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MatrixRoomDTO {
    private Long roomId;
    private String roomCode;
    private String building;
    private int floor;
    private int capacity;
    private String roomType;
}
