package com.ess.modules.constraint.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalDate;
import java.util.List;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExamTimeframeConfigDTO {

    @NotNull(message = "Ngày bắt đầu kỳ thi không được để trống")
    private LocalDate startDate;

    @NotNull(message = "Ngày kết thúc kỳ thi không được để trống")
    private LocalDate endDate;

    private List<@NotNull(message = "Ngày nghỉ không được để trống") LocalDate> excludedDates;

    @Valid
    @NotEmpty(message = "Cần cấu hình ít nhất 1 ca thi")
    private List<ExamSlotConfigDTO> slots;

    @Min(value = 1, message = "Số ca tối thiểu dự kiến phải >= 1")
    private int requiredSlots;
}