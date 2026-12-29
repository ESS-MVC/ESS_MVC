package com.ess.modules.lecturer.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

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
    @Size(max = 255, message = "Lý do ca bận không được vượt quá 255 ký tự.")
    private String reason;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private LocalDateTime createdAt;
}