package com.ess.modules.student.service;

import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.dto.FlagDetectionSummaryResponse;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import org.springframework.data.domain.Pageable;

public interface StudentFlagDetectionService {

    FlagDetectionSummaryResponse detectAndFlagEnrollments(String semesterId);

    PageResponse<StudentEnrollmentResponse> getSpecialCases(String semesterId, EnrollmentType type, Pageable pageable);

    StudentEnrollmentResponse overrideFlag(Long enrollmentId, OverrideFlagRequest request);

    StudentEnrollmentResponse overrideFlag(Long enrollmentId, String semesterId, OverrideFlagRequest request);
}
