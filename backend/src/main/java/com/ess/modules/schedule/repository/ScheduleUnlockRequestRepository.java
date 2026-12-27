package com.ess.modules.schedule.repository;

import com.ess.modules.schedule.entity.ScheduleUnlockRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ScheduleUnlockRequestRepository extends JpaRepository<ScheduleUnlockRequest, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ScheduleUnlockRequest r WHERE r.id = :id")
    Optional<ScheduleUnlockRequest> findByIdForUpdate(@Param("id") Long id);

    List<ScheduleUnlockRequest> findByStatusOrderByCreatedAtDesc(String status);

    List<ScheduleUnlockRequest> findAllByOrderByCreatedAtDesc();
}
