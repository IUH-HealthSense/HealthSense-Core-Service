package fit.iuh.se.hsnotification.reminder;

import fit.iuh.se.hsnotification.repository.*;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class ReminderMaintenance {
    private final MeasurementReminderRepository reminders;
    private final ReminderOccurrenceRepository occurrences;
    private final MeasurementReminderService service;
    private final EntityManager entityManager;

    @Transactional
    public void schedule(UUID id) {
        var reminder = reminders.findById(id).orElse(null);
        if (reminder == null) return;
        boolean active = service.activeMember(reminder.getUserId(), true);
        entityManager.refresh(reminder); // Snapshot may have changed while waiting for the account lock.
        Instant now = Instant.now();
        if (!reminder.isEnabled() || reminder.getDeletedAt() != null || reminder.getNextRunAt().isAfter(now)) return;
        Instant due = reminder.getNextRunAt();
        // Collapse downtime into one history entry; don't send a burst of stale reminders on restart.
        reminder.setNextRunAt(ReminderSchedule.next(reminder.getLocalTime(), MeasurementReminderService.TIMEZONE, reminder.getWeekdays(), now));
        if (!active) return;
        occurrences.save(ReminderOccurrence.builder().id(UUID.randomUUID()).reminderId(id)
                .userId(reminder.getUserId()).title(reminder.getTitle()).scheduledAt(due).status("UNREAD").round(0).build());
    }

    @Transactional
    public void snooze(UUID id) {
        var occurrence = occurrences.findById(id).orElse(null);
        if (occurrence == null) return;
        boolean active = service.activeMember(occurrence.getUserId(), true);
        entityManager.refresh(occurrence);
        Instant now = Instant.now();
        if (!"SNOOZED".equals(occurrence.getStatus()) || occurrence.getSnoozeUntil().isAfter(now)) return;
        var reminder = reminders.findById(occurrence.getReminderId()).orElseThrow();
        if (!active || !reminder.isEnabled() || reminder.getDeletedAt() != null) {
            occurrence.setStatus("CANCELLED"); return;
        }
        occurrence.setStatus("UNREAD"); occurrence.setRound(occurrence.getRound()+1);
    }

}
