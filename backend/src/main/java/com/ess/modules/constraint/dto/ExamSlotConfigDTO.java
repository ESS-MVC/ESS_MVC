package com.ess.modules.constraint.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalTime;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExamSlotConfigDTO {

    @Min(value = 1, message = "Số thứ tự ca phải từ 1 đến 4")
    @Max(value = 4, message = "Số thứ tự ca phải từ 1 đến 4")
    private int slotNumber;

    @NotBlank(message = "Tên ca thi không được để trống")
    private String label;

    @NotNull(message = "Giờ bắt đầu không được để trống")
    @JsonFormat(pattern = "HH:mm")
    private LocalTime startTime;

    private int durationMinutes;

    @Min(value = 15, message = "Khoảng nghỉ dọn phòng tối thiểu 15 phút")
    @Max(value = 30, message = "Khoảng nghỉ dọn phòng tối đa 30 phút")
    private int bufferMinutes;

    private boolean enabled;
}