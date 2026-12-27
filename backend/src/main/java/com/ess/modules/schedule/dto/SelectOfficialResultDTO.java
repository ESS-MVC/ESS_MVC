package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SelectOfficialResultDTO {
    private Long officialScheduleId;
    private String academicTerm;
    private String status;
    @JsonProperty("isOfficial")
    private boolean official;
    private List<Long> archivedScheduleIds;
}
