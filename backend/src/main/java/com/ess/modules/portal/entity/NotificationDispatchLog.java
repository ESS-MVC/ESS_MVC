package com.ess.modules.portal.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Entity
@Table(name = "notification_dispatch_logs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationDispatchLog {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "schedule_id", nullable = false)
    private Long scheduleId;

    @Builder.Default
    @Column(name = "notification_type", nullable = false, length = 30)
    private String notificationType = "PUBLISH";

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "exam_label", length = 512)
    private String examLabel;

    @Column(name = "recipient", nullable = false, length = 255)
    private String recipient;

    @Column(name = "recipient_role", nullable = false, length = 30)
    private String recipientRole;

    @Column(name = "subject", nullable = false, length = 512)
    private String subject;

    @Column(name = "body", columnDefinition = "TEXT")
    private String body;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Builder.Default
    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Builder.Default
    @Column(name = "lease_version", nullable = false)
    private long leaseVersion = 0L;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "dispatched_at", nullable = false)
    private LocalDateTime dispatchedAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now(BUSINESS_ZONE);
        if (notificationType == null || notificationType.isBlank()) {
            notificationType = "PUBLISH";
        }
        if (dispatchedAt == null) {
            dispatchedAt = now;
        }
        if (updatedAt == null) {
            updatedAt = dispatchedAt;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now(BUSINESS_ZONE);
    }
}
