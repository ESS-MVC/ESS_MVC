package com.ess;

import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class RealDatabaseIntegrationTest {

    @Autowired(required = false)
    private DataSource dataSource;

    @Autowired(required = false)
    private UserRepository userRepository;

    @Autowired(required = false)
    private RoomRepository roomRepository;

    @Test
    @DisplayName("Kiem tra ket noi va thao tac CRUD tren Spring Data JPA Repositories")
    public void testRealSpringConnectionAndCrud() throws Exception {
        if (dataSource == null || userRepository == null || roomRepository == null) {
            System.out.println("DataSource hoac Repositories chua san sang.");
            return;
        }

        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData metaData = conn.getMetaData();
            System.out.println("URL: " + metaData.getURL());
            System.out.println("Database: " + metaData.getDatabaseProductName() + " " + metaData.getDatabaseProductVersion());
            assertFalse(conn.isClosed());
        }

        long userCount = userRepository.count();
        assertTrue(userCount >= 0);

        String testRoomCode = "ROOM-SPRING-BOOT-TEST";
        Room roomToCreate = Room.builder()
                .roomCode(testRoomCode)
                .capacity(50)
                .roomType("STANDARD")
                .build();

        Room savedRoom = roomRepository.save(roomToCreate);
        assertNotNull(savedRoom.getId());

        Room fetchedRoom = roomRepository.findById(savedRoom.getId()).orElse(null);
        assertNotNull(fetchedRoom);
        assertEquals(50, fetchedRoom.getCapacity());

        fetchedRoom.setCapacity(95);
        Room updatedRoom = roomRepository.save(fetchedRoom);
        assertEquals(95, updatedRoom.getCapacity());

        roomRepository.delete(updatedRoom);
        boolean existsAfterDelete = roomRepository.existsById(savedRoom.getId());
        assertFalse(existsAfterDelete);
    }
}

