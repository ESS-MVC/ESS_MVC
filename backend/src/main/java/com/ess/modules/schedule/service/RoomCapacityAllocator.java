package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.StudentRegistration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Balances capped room counts and assigns contiguous slices in the supplied student order. */
final class RoomCapacityAllocator {

    private RoomCapacityAllocator() {
    }

    static Map<Long, List<StudentRegistration>> distribute(
            List<StudentRegistration> allStudents,
            List<Room> availableRooms,
            UnaryOperator<List<StudentRegistration>> sortStudents
    ) {
        if (availableRooms == null || availableRooms.isEmpty()) {
            throw new BusinessException("Không có phòng thi khả dụng để phân bổ thí sinh.");
        }
        Set<Long> distinctRooms = new HashSet<>();
        for (Room room : availableRooms) {
            if (room == null || room.getId() == null || room.getCapacity() < 0
                    || !distinctRooms.add(room.getId())) {
                throw new BusinessException("Danh sách phòng thi có phòng không hợp lệ hoặc trùng lặp.");
            }
        }

        List<StudentRegistration> sorted = sortStudents.apply(allStudents);
        long totalCapacity = availableRooms.stream().mapToLong(Room::getCapacity).sum();
        if (sorted.size() > totalCapacity) {
            throw new BusinessException("Tổng sức chứa các phòng (" + totalCapacity
                    + ") nhỏ hơn tổng số thí sinh (" + sorted.size() + ").");
        }

        int[] counts = balancedRoomCounts(sorted.size(), availableRooms);
        Map<Long, List<StudentRegistration>> allocation = new LinkedHashMap<>();
        int cursor = 0;
        for (int i = 0; i < counts.length; i++) {
            int end = cursor + counts[i];
            allocation.put(availableRooms.get(i).getId(), new ArrayList<>(sorted.subList(cursor, end)));
            cursor = end;
        }
        return allocation;
    }

    private static int[] balancedRoomCounts(int total, List<Room> rooms) {
        // Reuse V30's capped common fill level. Each room with space gets at most one
        // remaining student in input order, before assigning contiguous sorted slices.
        int low = 0;
        int high = total;
        while (low < high) {
            int level = low + (int) (((long) high - low + 1) / 2);
            long assigned = rooms.stream().mapToLong(room -> Math.min(room.getCapacity(), level)).sum();
            if (assigned <= total) {
                low = level;
            } else {
                high = level - 1;
            }
        }

        int[] counts = new int[rooms.size()];
        int remaining = total;
        for (int i = 0; i < counts.length; i++) {
            counts[i] = Math.min(rooms.get(i).getCapacity(), low);
            remaining -= counts[i];
        }
        for (int i = 0; i < counts.length && remaining > 0; i++) {
            if (counts[i] < rooms.get(i).getCapacity()) {
                counts[i]++;
                remaining--;
            }
        }
        return counts;
    }
}
