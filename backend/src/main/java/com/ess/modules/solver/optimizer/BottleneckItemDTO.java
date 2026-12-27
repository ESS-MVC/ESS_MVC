package com.ess.modules.solver.optimizer;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BottleneckItemDTO {
    private String severity;
    private String category;
    private String subjectCode;
    private String subjectName;
    private LocalDate examDate;
    private Integer slot;
    private int deficitCount;
    private int missingRooms;
    private String slotLabel;
    private String message;
    private String recommendation;
    private String targetRoute;
}
