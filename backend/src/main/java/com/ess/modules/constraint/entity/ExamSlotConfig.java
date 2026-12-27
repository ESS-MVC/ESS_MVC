package com.ess.modules.constraint.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalTime;

@Entity
@Table(name = "exam_slot_configs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamSlotConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "timeframe_id", nullable = false)
    private ExamTimeframeConfig timeframeConfig;

    @Column(name = "slot_number", nullable = false)
    private int slotNumber;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(name = "buffer_minutes", nullable = false)
    private int bufferMinutes;

    @Column(name = "enabled", nullable = false)
    @Builder.Default
    private boolean enabled = true;
}