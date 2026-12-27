package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.StudentRegistration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SeatingAllocationContractTest {

    @Test
    void facadeUsesTheOverridableStudentOrderAndReturnsIndependentMutableSlices() {
        var first = new StudentRegistration();
        var second = new StudentRegistration();
        var roster = new ArrayList<>(List.of(first, second));
        var orderCalls = new AtomicInteger();
        var service = new SeatingRollCallService(null, null) {
            @Override
            public List<StudentRegistration> sortVietnameseAZ(List<StudentRegistration> registrations) {
                assertSame(roster, registrations);
                orderCalls.incrementAndGet();
                return List.of(second, first);
            }
        };

        var assigned = service.distributeStudentsAcrossRooms(roster, List.of(room(9L), room(3L)));

        assertEquals(1, orderCalls.get());
        assertEquals(List.of(9L, 3L), List.copyOf(assigned.keySet()));
        assertSame(second, assigned.get(9L).getFirst());
        assertSame(first, assigned.get(3L).getFirst());
        assigned.get(9L).clear();
        assigned.remove(3L);
        assertSame(first, roster.get(0));
        assertSame(second, roster.get(1));
        assertEquals(2, roster.size());
    }

    @Test
    void roomValidationPrecedesSortingAndNullRosterStillProducesMutableEmptySlices() {
        var service = new SeatingRollCallService(null, null);
        var invalid = new SeatingRollCallService(null, null) {
            @Override
            public List<StudentRegistration> sortVietnameseAZ(List<StudentRegistration> registrations) {
                throw new AssertionError("Invalid rooms must be rejected before sorting");
            }
        };

        assertEquals("Không có phòng thi khả dụng để phân bổ thí sinh.", assertThrows(BusinessException.class,
                () -> invalid.distributeStudentsAcrossRooms(null, null)).getMessage());
        assertEquals("Danh sách phòng thi có phòng không hợp lệ hoặc trùng lặp.", assertThrows(BusinessException.class,
                () -> invalid.distributeStudentsAcrossRooms(null, Collections.singletonList(null))).getMessage());

        var assigned = service.distributeStudentsAcrossRooms(null, List.of(room(9L), room(3L)));
        assertEquals(List.of(9L, 3L), List.copyOf(assigned.keySet()));
        assertEquals(List.of(), assigned.get(9L));
        assertEquals(List.of(), assigned.get(3L));
        assigned.get(9L).add(new StudentRegistration());
        assertEquals(1, assigned.get(9L).size());
        assertEquals(List.of(), assigned.get(3L));
    }

    private static Room room(long id) {
        return Room.builder().id(id).capacity(1).build();
    }
}
