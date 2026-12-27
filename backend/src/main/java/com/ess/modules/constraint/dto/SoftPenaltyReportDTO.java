package com.ess.modules.constraint.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SoftPenaltyReportDTO {
    private double totalPenalty;
    private double fitnessScore;
    private int sc06UnknownRegistrations;
    private int sc06MissingClassRegistrations;
    @Builder.Default
    private Map<String, Double> breakdownByConstraint = new LinkedHashMap<>();
    @Builder.Default
    private List<String> suboptimalCases = new ArrayList<>();
}

