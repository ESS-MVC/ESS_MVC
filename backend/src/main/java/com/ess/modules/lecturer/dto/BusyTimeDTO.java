package com.ess.modules.lecturer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalDate;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BusyTimeDTO {
    private Long id;
    private Long teacherId;
    private String teacherCode;
    @NotNull(message = "Ngày bận không được để trống")
    private LocalDate busyDate;

    @Min(value = 1, message = "Ca bận phải từ 1 đến 4")
    @Max(value = 4, message = "Ca bận phải từ 1 đến 4")
    private int busySlot; // Ca 1, 2, 3, 4
    private String reason;
}