package com.ess.modules.room.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "rooms")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Room {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    public Long getId() { return id; }

    @Column(name = "room_code", nullable = false, unique = true, length = 50)
    private String roomCode;
    public String getRoomCode() { return roomCode; }

    @Column(name = "capacity", nullable = false)
    private int capacity;

    // Persist the canonical RoomType name (including DRAWING) in the existing VARCHAR.
    @Column(name = "room_type", nullable = false, length = 50)
    private String roomType;

    @Column(name = "building", length = 50)
    private String building;

    @Column(name = "floor")
    @Builder.Default
    private int floor = 1;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean isActive = true;
}
