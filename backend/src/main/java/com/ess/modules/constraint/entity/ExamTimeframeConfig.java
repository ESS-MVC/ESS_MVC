package com.ess.modules.constraint.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "exam_timeframe_configs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamTimeframeConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "required_slots", nullable = false)
    private int requiredSlots;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "exam_excluded_dates", joinColumns = @JoinColumn(name = "timeframe_id"))
    @Column(name = "excluded_date", nullable = false)
    @Builder.Default
    private Set<LocalDate> excludedDates = new HashSet<>();

    @OneToMany(mappedBy = "timeframeConfig", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("slotNumber ASC")
    @Builder.Default
    private List<ExamSlotConfig> slots = new ArrayList<>();
}