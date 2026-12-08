package fit.iuh.se.hsnotification.reminder;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;
import java.util.UUID;

@Entity @Table(name="reminder_occurrences") @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class ReminderOccurrence {
    @Id private UUID id;
    @Column(name="reminder_id", nullable=false) private UUID reminderId;
    @Column(name="user_id", nullable=false) private Long userId;
    @Column(nullable=false, length=100) private String title;
    @Column(name="scheduled_at", nullable=false) private Instant scheduledAt;
    @Column(nullable=false, length=20) private String status;
    @Column(nullable=false) private int round;
    @Column(name="snooze_until") private Instant snoozeUntil;
    @Column(name="seen_at") private Instant seenAt;
}

