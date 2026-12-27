package com.ess.modules.student.dto;

import com.ess.common.enums.EnrollmentType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateStudentRegistrationRequest {

    @NotBlank(message = "Mã sinh viên không được để trống")
    @Size(max = 50, message = "Mã sinh viên tối đa 50 ký tự")
    private String mssv;

    @NotBlank(message = "Họ và tên không được để trống")
    @Size(max = 150, message = "Họ và tên tối đa 150 ký tự")
    private String fullName;

    @Size(max = 50, message = "Lớp tối đa 50 ký tự")
    private String classGroup;

    @Size(max = 100, message = "Ngành học tối đa 100 ký tự")
    private String major;

    @Size(max = 20, message = "Mã học phần tối đa 20 ký tự")
    private String subjectCode;

    @Size(max = 50, message = "Số báo danh tối đa 50 ký tự")
    private String sbd;

    @Min(value = 0, message = "Số ghế phải lớn hơn hoặc bằng 0")
    private Integer seatNumber;

    private EnrollmentType enrollmentType;

    @Size(max = 255, message = "Ghi chú tối đa 255 ký tự")
    private String note;

    @Size(max = 30, message = "Nguồn bản ghi tối đa 30 ký tự")
    private String source;

    private Long registrationId;

    private Long enrollmentId;

    @Size(max = 50, message = "Mã học kỳ tối đa 50 ký tự")
    private String semesterId;

    private Long scheduleId;
}
