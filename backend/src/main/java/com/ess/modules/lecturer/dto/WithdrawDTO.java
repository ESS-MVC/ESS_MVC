package com.ess.modules.lecturer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WithdrawDTO {
    @NotNull(message = "ID giảng viên không được để trống")
    private Long teacherId;

    @NotNull(message = "ID ca thi không được để trống")
    private Long sessionId;

    @NotBlank(message = "Lý do xin rút không được để trống")
    private String reason;

    private Long proposedSubstituteId;
}
