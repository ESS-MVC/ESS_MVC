package com.ess.modules.schedule.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DragDropDTO {
    @NotNull(message = "ID ca thi không được để trống")
    private Long sessionId;

    @NotNull(message = "ID phòng thi đích không được để trống")
    private Long targetRoomId;

    @NotNull(message = "Ngày thi đích không được để trống")
    private LocalDate targetDate;

    @Min(value = 1, message = "Ca thi phải từ 1 đến 4")
    @Max(value = 4, message = "Ca thi phải từ 1 đến 4")
    private int targetTimeSlot;
}
