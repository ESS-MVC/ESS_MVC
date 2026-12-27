package com.ess.modules.lecturer.repository;

import com.ess.modules.lecturer.entity.WithdrawRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WithdrawRequestRepository extends JpaRepository<WithdrawRequest, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WithdrawRequest w WHERE w.id = :id")
    Optional<WithdrawRequest> findByIdForUpdate(@Param("id") Long id);

    // Scalar routing read; do not attach a stale request entity before taking its write lock.
    @Query("SELECT w.status FROM WithdrawRequest w WHERE w.id = :id")
    Optional<String> findStatusById(@Param("id") Long id);

    @Query("SELECT w.sessionId FROM WithdrawRequest w WHERE w.id = :id")
    Optional<Long> findSessionIdByRequestId(@Param("id") Long id);

    List<WithdrawRequest> findByTeacherIdOrderByCreatedAtDesc(Long teacherId);

    List<WithdrawRequest> findByProposedSubstituteIdOrderByCreatedAtDesc(Long proposedSubstituteId);

    List<WithdrawRequest> findByProposedSubstituteIdAndStatusOrderByCreatedAtDesc(
            Long proposedSubstituteId, String status);

    List<WithdrawRequest> findAllByOrderByCreatedAtDesc();

    List<WithdrawRequest> findByStatusOrderByCreatedAtDesc(String status);

    boolean existsByTeacherIdAndSessionIdAndStatus(Long teacherId, Long sessionId, String status);

    boolean existsByTeacherIdAndSessionIdAndStatusIn(Long teacherId, Long sessionId, Collection<String> statuses);
    List<WithdrawRequest> findByTeacherIdAndSessionIdOrderByCreatedAtDesc(Long teacherId, Long sessionId);

    long deleteByTeacherIdAndSessionIdAndStatus(Long teacherId, Long sessionId, String status);

    Optional<WithdrawRequest> findByIdAndTeacherId(Long id, Long teacherId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WithdrawRequest w WHERE w.id = :id AND w.teacherId = :teacherId")
    Optional<WithdrawRequest> findByIdAndTeacherIdForUpdate(
            @Param("id") Long id, @Param("teacherId") Long teacherId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM WithdrawRequest w WHERE w.id = :id AND w.teacherId = :teacherId AND w.status IN :statuses")
    int deleteByIdAndTeacherIdAndStatusIn(
            @Param("id") Long id,
            @Param("teacherId") Long teacherId,
            @Param("statuses") Collection<String> statuses);

    long countByTeacherIdAndStatus(Long teacherId, String status);

    long countByTeacherIdAndStatusIn(Long teacherId, Collection<String> statuses);
}
