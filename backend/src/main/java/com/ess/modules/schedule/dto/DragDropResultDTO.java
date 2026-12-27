package com.ess.modules.schedule.dto;

import com.ess.modules.solver.validator.Conflict;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DragDropResultDTO {
    private boolean moved;
    private String message;
    private MatrixSessionDTO session;
    private List<Conflict> conflicts;
}
