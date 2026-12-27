package com.ess.modules.lecturer.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LecturerDTO {

    /** Email giang vien phai co duoi @qnu.edu.vn (khong phan biet hoa thuong). */
    public static final String QNU_EMAIL_REGEX = "(?i)^[A-Za-z0-9._%+-]+@qnu\\.edu\\.vn$";

    private Long id;

    @NotBlank(message = "Mã giảng viên không được để trống")
    @JsonAlias("lecturerCode")
    private String teacherCode;

    @NotBlank(message = "Họ tên giảng viên không được để trống")
    private String fullName;

    @NotBlank(message = "Email không được để trống")
    @Pattern(regexp = QNU_EMAIL_REGEX, message = "Email phải có đuôi @qnu.edu.vn")
    private String email;

    private String phone;

    @Min(value = 1, message = "Định mức ca coi thi phải là số nguyên dương lớn hơn 0")
    @JsonAlias("maxSlots")
    private int maxDutySlots;

    /** Khoa. */
    private Long facultyId;

    /** Bo mon. Keep the numeric property for existing clients. */
    @Positive(message = "ID bộ môn phải là số nguyên dương")
    @Setter(AccessLevel.NONE)
    private Long departmentId;

    @JsonSetter("departmentId")
    public void readDepartmentId(JsonNode value) {
        if (value == null || value.isNull()) {
            departmentId = null;
            return;
        }
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            departmentId = value.longValue();
            return;
        }
        if (value.isTextual()) {
            String text = value.textValue().strip();
            if (text.matches("[0-9]{1,19}")) {
                try {
                    departmentId = Long.valueOf(text);
                    return;
                } catch (NumberFormatException ignored) {
                    // Value outside the signed BIGINT range.
                }
            }
        }
        throw new IllegalArgumentException("ID bộ môn phải là số nguyên dương trong phạm vi BIGINT hoặc null.");
    }

    /** Exact decimal representation for browser clients that cannot represent the full BIGINT range. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public String getDepartmentIdExact() {
        return departmentId == null ? null : departmentId.toString();
    }

        /** Khoa JSON la "isActive" (giao dien dang dung ten nay); van nhan them "active". */
    @Getter(onMethod_ = @JsonProperty("isActive"))
    @Setter(onMethod_ = {@JsonProperty("isActive"), @JsonAlias("active")})
    private boolean isActive;
}
