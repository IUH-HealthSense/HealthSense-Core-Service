package fit.iuh.se.hsnotification.reminder;

import jakarta.persistence.*;
import lombok.*;
import java.time.*;
import java.util.UUID;

@Entity @Table(name="measurement_reminders") @Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
public class MeasurementReminder {
    @Id private UUID id;
    @Column(name="user_id", nullable=false) private Long userId;
    @Column(nullable=false, length=100) private String title;
    @Column(name="local_time", nullable=false) private LocalTime localTime;
    @Column(nullable=false, length=100) private String timezone;
    @Column(nullable=false) private int weekdays;
    @Column(nullable=false) private boolean enabled;
    @Column(name="next_run_at", nullable=false) private Instant nextRunAt;
    @Column(name="created_at", nullable=false) private Instant createdAt;
    @Column(name="updated_at", nullable=false) private Instant updatedAt;
    @Column(name="deleted_at") private Instant deletedAt;
}

