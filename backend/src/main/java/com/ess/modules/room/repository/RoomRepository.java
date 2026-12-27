package com.ess.modules.room.repository;

import com.ess.modules.room.entity.Room;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RoomRepository extends JpaRepository<Room, Long>, JpaSpecificationExecutor<Room> {

    Optional<Room> findByRoomCode(String roomCode);

    boolean existsByRoomCode(String roomCode);

    @Query("SELECT COALESCE(SUM(r.capacity), 0L) FROM Room r WHERE r.isActive = true AND r.roomType IN :roomTypes")
    Long sumActiveCapacityByRoomTypes(@Param("roomTypes") List<String> roomTypes);
}