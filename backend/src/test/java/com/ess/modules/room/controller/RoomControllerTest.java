package com.ess.modules.room.controller;

import com.ess.common.enums.RoomType;
import com.ess.modules.room.dto.RoomDTO;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

class RoomControllerTest {

    @Test
    void allRoomEndpointsRequireManagementRoles() {
        assertAll(
                () -> assertProtected("getAllRooms", "hasAnyRole('ADMIN', 'EXAM_OFFICER')",
                String.class, RoomType.class, Integer.class, Integer.class),
                () -> assertProtected("getRoomById", "hasAnyRole('ADMIN', 'EXAM_OFFICER')", Long.class),
                () -> assertProtected("createRoom", "hasRole('EXAM_OFFICER')", RoomDTO.class),
                () -> assertProtected("updateRoom", "hasRole('EXAM_OFFICER')", Long.class, RoomDTO.class),
                () -> assertProtected("deleteRoom", "hasRole('EXAM_OFFICER')", Long.class),
                () -> assertProtected("importRoomsExcel", "hasRole('EXAM_OFFICER')", MultipartFile.class),
                () -> assertProtected("exportRoomsExcel", "hasAnyRole('ADMIN', 'EXAM_OFFICER')",
                        String.class, RoomType.class));
    }

    private void assertProtected(String methodName, String expression, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Method method = RoomController.class.getMethod(methodName, parameterTypes);
        PreAuthorize authorization = method.getAnnotation(PreAuthorize.class);

        assertNotNull(authorization, methodName + " must have @PreAuthorize");
        assertEquals(expression, authorization.value());
    }
}
