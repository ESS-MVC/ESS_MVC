package com.ess.modules.constraint.repository;

import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import org.hibernate.Hibernate;

import java.util.Optional;

public interface ExamTimeframeConfigRepository extends JpaRepository<ExamTimeframeConfig, Long> {
    // Fetch the slot List independently of excluded dates. A join of both to-many
    // collections creates a Cartesian product, repeating each slot for every holiday.
    // Hibernate's List/bag retains those duplicates, falsely invalidating HC-09 buffers.
    @Query("select distinct t from ExamTimeframeConfig t left join fetch t.slots where t.id = (select max(c.id) from ExamTimeframeConfig c)")
    Optional<ExamTimeframeConfig> findLatestWithSlots();

    // Keep the existing repository contract: both collections initialized when returned,
    // including callers outside a service transaction (e.g. DTO/view/clock resolution).
    @Transactional(readOnly = true)
    default Optional<ExamTimeframeConfig> findTopByOrderByIdDesc() {
        return findLatestWithSlots().map(config -> {
            Hibernate.initialize(config.getExcludedDates());
            return config;
        });
    }
}