package com.ess.modules.schedule.proposal;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;
import lombok.*;

@Entity
@Table(name = "co_invigilation_proposals")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class CoInvigilationProposal {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="exam_session_id", nullable=false) private Long examSessionId;
    @Column(name="requested_by_invigilator_id", nullable=false) private Long requestedByInvigilatorId;
    @Column(name="proposed_invigilator_id", nullable=false) private Long proposedInvigilatorId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name="session_state_hash", nullable=false, length=64) private String sessionStateHash;
    @Enumerated(EnumType.STRING) @Column(nullable=false, length=24) private Status status;
    @Column(nullable=false, length=500) private String reason;
    @Column(name="peer_confirmed_at") private LocalDateTime peerConfirmedAt;
    @Column(name="reviewed_by_user_id") private Long reviewedByUserId;
    @Column(name="reviewed_at") private LocalDateTime reviewedAt;
    @Column(name="applied_at") private LocalDateTime appliedAt;
    @Column(name="created_at", nullable=false) private LocalDateTime createdAt;
    @Column(name="decision_note", length=500) private String decisionNote;
    public enum Status { PENDING_PEER, PENDING_OFFICER, APPLIED, REJECTED, CANCELLED, STALE }
}
