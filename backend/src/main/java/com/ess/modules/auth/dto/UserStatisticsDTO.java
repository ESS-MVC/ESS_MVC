package com.ess.modules.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserStatisticsDTO {
    private long totalUsers;
    private long adminCount;
    private long officerCount;
    private long teacherCount;
    private long studentCount;
    private long lockedCount;
}
