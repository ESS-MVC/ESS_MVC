package com.ess.modules.student.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AccessLevel;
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
public class SubjectDTO {

    private Long id;

    @NotBlank(message = "Mã môn học không được để trống")
    @Size(max = 50, message = "Mã môn học tối đa 50 ký tự")
    private String subjectCode;

    @NotBlank(message = "Tên môn học không được để trống")
    @Size(max = 255, message = "Tên môn học tối đa 255 ký tự")
    private String subjectName;

    @NotBlank(message = "Khoa quản lý không được để trống")
    @Size(max = 150, message = "Khoa quản lý tối đa 150 ký tự")
    private String faculty;

    @NotBlank(message = "Hình thức thi không được để trống")
    private String examFormat;

    @NotBlank(message = "Yêu cầu phòng không được để trống")
    private String specialRoomRequirement;

    // Missing update property preserves the existing duration; explicit JSON null is invalid.
    @JsonSetter(nulls = Nulls.FAIL)
    private Integer defaultDuration;

    @Min(value = 0, message = "Sĩ số dự kiến phải lớn hơn hoặc bằng 0")
    private int expectedStudents;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Long responsibleDepartmentId;

    @JsonIgnore
    @Setter(AccessLevel.NONE)
    private boolean responsibleDepartmentIdSupplied;

    // A JSON number loses precision above 2^53-1 when parsed by JavaScript.
    @JsonSerialize(using = ToStringSerializer.class)
    public Long getResponsibleDepartmentId() {
        return responsibleDepartmentId;
    }

    @JsonSetter("responsibleDepartmentId")
    public void readResponsibleDepartmentId(JsonNode value) {
        responsibleDepartmentIdSupplied = true;
        if (value == null || value.isNull()) {
            responsibleDepartmentId = null;
            return;
        }
        Long parsed = null;
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            parsed = value.longValue();
        } else if (value.isTextual()) {
            String text = value.textValue().strip();
            if (text.matches("[0-9]{1,19}")) {
                try {
                    parsed = Long.valueOf(text);
                } catch (NumberFormatException ignored) {
                    // Value outside signed BIGINT range.
                }
            }
        }
        if (parsed == null || parsed <= 0) {
            throw new IllegalArgumentException("ID bộ môn phải là số nguyên dương trong phạm vi BIGINT hoặc null.");
        }
        responsibleDepartmentId = parsed;
    }

    @JsonProperty("isGeneral")
    private boolean isGeneral;

    @JsonProperty("isGeneral")
    public boolean isGeneral() {
        return isGeneral;
    }

    @JsonProperty("isGeneral")
    public void setGeneral(boolean general) {
        isGeneral = general;
    }
}
