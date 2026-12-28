package com.ess.modules.schedule.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MatrixInvigilatorDTO {
    private Long id;
    private String teacherCode;
    private String fullName;
    /** Internal catalog evidence for HC-07 presentation; leave the JSON shape unchanged. */
    @JsonIgnore
    private Long departmentId;
}
