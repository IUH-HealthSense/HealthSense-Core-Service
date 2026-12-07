package fit.iuh.se.hschat.entity;

import fit.iuh.se.hschat.entity.enums.ConsultationCallStatus;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "consultation_calls")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class ConsultationCall {
    @Id private UUID id;
    @Column(name = "session_id", nullable = false) private Long sessionId;
    @Column(name = "caller_id", nullable = false) private Long callerId;
    @Column(name = "callee_id", nullable = false) private Long calleeId;
    @Column(name = "request_id", nullable = false) private UUID requestId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private ConsultationCallStatus status;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "ringing_expires_at", nullable = false) private Instant ringingExpiresAt;
    @Column(name = "accepted_at") private Instant acceptedAt;
    @Column(name = "started_at") private Instant startedAt;
    @Column(name = "ended_at") private Instant endedAt;
    @Column(name = "end_reason", length = 40) private String endReason;
    @Column(name = "caller_joined_at") private Instant callerJoinedAt;
    @Column(name = "callee_joined_at") private Instant calleeJoinedAt;
    @Column(name = "caller_seen_at") private Instant callerSeenAt;
    @Column(name = "callee_seen_at") private Instant calleeSeenAt;
    @Column(name = "caller_client_id") private UUID callerClientId;
    @Column(name = "callee_client_id") private UUID calleeClientId;
    @Column(name = "room_closed", nullable = false) private boolean roomClosed;
    @Column(name = "message_projected", nullable = false) private boolean messageProjected;

    public String roomName() { return "consultation-call-" + id; }
    public long durationSeconds() {
        return startedAt == null || endedAt == null ? 0 : Math.max(0, java.time.Duration.between(startedAt, endedAt).getSeconds());
    }
}
