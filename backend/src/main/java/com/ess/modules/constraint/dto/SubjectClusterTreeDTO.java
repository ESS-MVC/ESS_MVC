package com.ess.modules.constraint.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubjectClusterTreeDTO {
    private List<SubjectClusterItemDTO> items;
    private List<SubjectClusterItemDTO> generalSubjects;
    private Map<String, List<SubjectClusterItemDTO>> specializedByFaculty;
    private List<List<SubjectClusterItemDTO>> parallelSlotGroups;
    private int totalSubjects;
    private int generalCount;
    private int specializedCount;
}
