package com.ess.modules.schedule.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScheduleRequestDTO {
    @NotBlank(message = "Học kỳ không được để trống")
    @Size(max = 50, message = "Mã học kỳ không được vượt quá 50 ký tự")
    private String academicTerm;

    @NotNull(message = "Ngày bắt đầu không được để trống")
    private LocalDate startDate;

    @NotNull(message = "Ngày kết thúc không được để trống")
    private LocalDate endDate;

    @Min(value = 1, message = "ID khoa phải là số dương")
    private Long organizingFacultyId;

    private List<Long> subjectIds;
    private List<Long> availableRoomIds;

    @Min(value = 1, message = "Kích thước quần thể phải lớn hơn hoặc bằng 1")
    @Max(value = 1000, message = "Kích thước quần thể không được vượt quá 1000")
    private Integer populationSize;

    @Min(value = 1, message = "Số thế hệ tối đa phải lớn hơn hoặc bằng 1")
    @Max(value = 1000, message = "Số thế hệ tối đa không được vượt quá 1000")
    private Integer maxGenerations;

    @Min(value = 1, message = "Số phương án lịch thi phải lớn hơn hoặc bằng 1")
    @Max(value = 20, message = "Số phương án lịch thi không được vượt quá 20")
    private Integer solutionCount;

    @Min(value = 1, message = "Số giám thị trắc nghiệm phải là 1 hoặc 2")
    @Max(value = 2, message = "Số giám thị trắc nghiệm phải là 1 hoặc 2")
    private Integer mcqProctors;
}
