package fit.iuh.se.hsnotification.repository;

import fit.iuh.se.hsnotification.reminder.ReminderOccurrence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.*;
import java.time.Instant;
import java.util.*;

public interface ReminderOccurrenceRepository extends JpaRepository<ReminderOccurrence, UUID> {
    Optional<ReminderOccurrence> findByReminderIdAndScheduledAt(UUID reminderId, Instant scheduledAt);
    List<ReminderOccurrence> findByReminderIdAndStatusIn(UUID reminderId, Collection<String> statuses);
    @Query("select o.id from ReminderOccurrence o where o.status = 'SNOOZED' and o.snoozeUntil <= :now order by o.snoozeUntil")
    List<UUID> findDueSnoozes(Instant now, Pageable pageable);
    @Query("select o from ReminderOccurrence o where o.userId = :userId "
            + "and (coalesce(o.snoozeUntil, o.scheduledAt) >= :since or o.status = 'SNOOZED') "
            + "order by coalesce(o.snoozeUntil, o.scheduledAt) desc")
    List<ReminderOccurrence> findForMobileSync(Long userId, Instant since, Pageable pageable);
}

