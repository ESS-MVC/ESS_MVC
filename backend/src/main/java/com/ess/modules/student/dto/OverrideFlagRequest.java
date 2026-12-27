package com.ess.modules.student.dto;

import com.ess.common.enums.EnrollmentType;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OverrideFlagRequest {

    @NotNull(message = "Loại cờ đăng ký không được để trống")
    private EnrollmentType enrollmentType;

    private String reason;
}
