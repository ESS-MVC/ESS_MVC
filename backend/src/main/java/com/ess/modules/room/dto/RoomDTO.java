package com.ess.modules.room.dto;

import com.ess.common.enums.RoomType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoomDTO {

    private Long id;

    @NotBlank(message = "Mã phòng thi không được để trống")
    @Size(max = 50, message = "Mã phòng thi không được vượt quá 50 ký tự")
    private String roomCode;

    @NotNull(message = "Sức chứa không được để trống")
    @Max(value = 500, message = "Sức chứa phòng thi không được vượt quá 500 chỗ")
    @Min(value = 1, message = "Sức chứa phòng thi phải lớn hơn 0")
    private Integer capacity;

    private RoomType roomType;

    private String building;

    @Min(value = 1, message = "Số tầng phòng thi phải >= 1")
    private Integer floor;

    private Boolean isActive;
}
