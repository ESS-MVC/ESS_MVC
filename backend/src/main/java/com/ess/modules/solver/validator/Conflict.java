package com.ess.modules.solver.validator;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Conflict {
    private String conflictType;
    private Long sessionId1;
    private Long sessionId2;
    private String description;
    private boolean isHardConstraint;
}
