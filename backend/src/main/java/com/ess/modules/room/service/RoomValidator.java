package com.ess.modules.room.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.dto.RoomDTO;
import org.springframework.stereotype.Component;

@Component
public class RoomValidator {
    
    public void validateRoomCapacity(RoomDTO dto) {
    if (dto.getRoomCode() == null || dto.getRoomCode().isBlank()) {
        throw new BusinessException("Mã phòng thi không được để trống");
    }
    if (dto.getRoomCode().trim().length() > 50) {
        throw new BusinessException("Mã phòng thi không được vượt quá 50 ký tự");
    }
    if (dto.getCapacity() == null || dto.getCapacity() <= 0) {
        throw new BusinessException("Sức chứa phòng thi '" + dto.getRoomCode().trim() + "' phải lớn hơn 0");
    }
    if (dto.getCapacity() > 500) {
        throw new BusinessException("Sức chứa phòng thi vượt quá giới hạn tối đa (500 chỗ)");
    }
    if (dto.getFloor() != null && dto.getFloor() < 1) {
        throw new BusinessException("Số tầng phòng thi phải >= 1");
    }
}
}
