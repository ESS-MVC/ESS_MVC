package com.ess.modules.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Immutable;

import java.time.LocalDateTime;

@Entity
@Immutable
@Table(name = "audit_logs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "action", nullable = false, length = 100, updatable = false)
    private String action;

    @Column(name = "target_entity", nullable = false, length = 100, updatable = false)
    private String targetEntity;

    @Column(name = "before_state_json", columnDefinition = "TEXT", updatable = false)
    private String beforeStateJson;

    @Column(name = "after_state_json", columnDefinition = "TEXT", updatable = false)
    private String afterStateJson;

    @Column(name = "ip_address", length = 50, updatable = false)
    private String ipAddress;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }

    @PreUpdate
    protected void preventUpdate() {
        throw new UnsupportedOperationException(
                "Bảng audit_logs tuân thủ quy tắc INSERT ONLY, nghiêm cấm sửa đổi bản ghi lịch sử.");
    }

    @PreRemove
    protected void preventRemove() {
        throw new UnsupportedOperationException(
                "Bảng audit_logs tuân thủ quy tắc INSERT ONLY (lưu trữ 5 năm), nghiêm cấm xóa bản ghi lịch sử.");
    }
}
