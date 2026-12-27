package com.ess.modules.portal.repository;

import com.ess.modules.portal.entity.NotificationDispatchLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface NotificationDispatchLogRepository extends JpaRepository<NotificationDispatchLog, Long> {
    List<NotificationDispatchLog> findByScheduleIdOrderByIdAsc(Long scheduleId);

    List<NotificationDispatchLog> findAllByOrderByDispatchedAtDescIdDesc();

    void deleteByScheduleId(Long scheduleId);

    long countByNotificationTypeAndStatus(String notificationType, String status);

    List<NotificationDispatchLog> findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc(String notificationType);

    List<NotificationDispatchLog> findByNotificationTypeAndStatusOrderByIdAsc(String notificationType, String status);

    List<NotificationDispatchLog> findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(
            String notificationType,
            String status,
            LocalDateTime cutoff
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.updatedAt = :newLeaseAt, n.errorMessage = NULL, " +
            "n.leaseVersion = n.leaseVersion + 1 " +
            "WHERE n.id = :id AND n.status = 'PENDING' AND (n.updatedAt IS NULL OR n.updatedAt <= :staleBefore)")
    int reclaimStalePendingLog(
            @Param("id") Long id,
            @Param("staleBefore") LocalDateTime staleBefore,
            @Param("newLeaseAt") LocalDateTime newLeaseAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.status = 'PENDING', n.errorMessage = NULL, " +
            "n.updatedAt = :newLeaseAt, n.leaseVersion = n.leaseVersion + 1 " +
            "WHERE n.id = :id AND n.status = 'FAILED'")
    int claimFailedLogForRetry(
            @Param("id") Long id,
            @Param("newLeaseAt") LocalDateTime newLeaseAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.leaseVersion = :nextVersion, n.updatedAt = :claimedAt " +
            "WHERE n.id = :id AND n.status = 'PENDING' AND n.leaseVersion = :expectedVersion")
    int claimPendingPublishForDelivery(
            @Param("id") Long id,
            @Param("expectedVersion") long expectedVersion,
            @Param("nextVersion") long nextVersion,
            @Param("claimedAt") LocalDateTime claimedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.updatedAt = :renewedAt " +
            "WHERE n.id = :id AND n.status = 'PENDING' AND n.leaseVersion = :expectedVersion")
    int renewPendingLease(
            @Param("id") Long id,
            @Param("expectedVersion") long expectedVersion,
            @Param("renewedAt") LocalDateTime renewedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.status = :status, n.retryCount = :retryCount, " +
            "n.errorMessage = :errorMessage, n.dispatchedAt = :dispatchedAt, n.updatedAt = :updatedAt " +
            "WHERE n.id = :id AND n.status = 'PENDING' AND n.leaseVersion = :expectedVersion")
    int completePublishDelivery(
            @Param("id") Long id,
            @Param("expectedVersion") long expectedVersion,
            @Param("status") String status,
            @Param("retryCount") int retryCount,
            @Param("errorMessage") String errorMessage,
            @Param("dispatchedAt") LocalDateTime dispatchedAt,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE NotificationDispatchLog n SET n.status = :status, n.retryCount = :retryCount, " +
            "n.errorMessage = :errorMessage, n.examLabel = :examLabel, n.subject = :subject, n.body = :body, " +
            "n.dispatchedAt = :dispatchedAt, n.updatedAt = :updatedAt " +
            "WHERE n.id = :id AND n.status = 'PENDING' AND n.leaseVersion = :expectedVersion")
    int completeReminderDelivery(
            @Param("id") Long id,
            @Param("expectedVersion") long expectedVersion,
            @Param("status") String status,
            @Param("retryCount") int retryCount,
            @Param("errorMessage") String errorMessage,
            @Param("examLabel") String examLabel,
            @Param("subject") String subject,
            @Param("body") String body,
            @Param("dispatchedAt") LocalDateTime dispatchedAt,
            @Param("updatedAt") LocalDateTime updatedAt
    );

    Optional<NotificationDispatchLog> findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
            String notificationType,
            Long sessionId,
            String recipient
    );

    boolean existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
            String notificationType,
            Long sessionId,
            String recipient,
            String status
    );

    long countByNotificationTypeAndStatusAndDispatchedAtGreaterThanEqual(
            String notificationType,
            String status,
            LocalDateTime startOfDay
    );
}
