package com.ess.modules.student.dto;

import com.ess.common.enums.EnrollmentType;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudentDTO {
    private Long id;
    private String source;
    private Long registrationId;
    private Long enrollmentId;
    private String semesterId;
    private Long scheduleId;
    private String scheduleStatus;
    private String mssv;
    private String fullName;
    private String middleName;
    private String firstName;
    private String classGroup;
    private String cohort;
    private String faculty;
    private String major;
    private String subjectCode;
    private String subjectName;
    private String sbd;
    private int seatNumber;
    private EnrollmentType enrollmentType;

    @JsonProperty("isRetake")
    private boolean isRetake;

    @JsonProperty("isAccelerated")
    private boolean isAccelerated;

    @JsonProperty("isCrossEnrolled")
    private boolean isCrossEnrolled;

    private String note;

    @JsonProperty("isRetake")
    public boolean isRetake() {
        return isRetake;
    }

    @JsonProperty("isRetake")
    public void setRetake(boolean isRetake) {
        this.isRetake = isRetake;
    }

    @JsonProperty("isAccelerated")
    public boolean isAccelerated() {
        return isAccelerated;
    }

    @JsonProperty("isAccelerated")
    public void setAccelerated(boolean isAccelerated) {
        this.isAccelerated = isAccelerated;
    }

    @JsonProperty("isCrossEnrolled")
    public boolean isCrossEnrolled() {
        return isCrossEnrolled;
    }

    @JsonProperty("isCrossEnrolled")
    public void setCrossEnrolled(boolean isCrossEnrolled) {
        this.isCrossEnrolled = isCrossEnrolled;
    }
}

