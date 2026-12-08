package fit.iuh.se.hsapplication.scheduler;

import fit.iuh.se.hsnotification.repository.*;
import fit.iuh.se.hsnotification.reminder.ReminderMaintenance;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

@Component @RequiredArgsConstructor @Slf4j
public class MeasurementReminderScheduler {
    private final MeasurementReminderRepository reminders;
    private final ReminderOccurrenceRepository occurrences;
    private final ReminderMaintenance maintenance;

    @Scheduled(fixedDelayString="${app.reminders.scheduler-delay-ms:10000}")
    @SchedulerLock(name="measurementReminders", lockAtMostFor="PT5M")
    public void tick() {
        for (var id : reminders.findDue(Instant.now(), PageRequest.of(0, 100))) attempt(id, maintenance::schedule);
        for (var id : occurrences.findDueSnoozes(Instant.now(), PageRequest.of(0, 100))) attempt(id, maintenance::snooze);
    }

    private void attempt(UUID id, Consumer<UUID> action) {
        try { action.accept(id); }
        catch (RuntimeException e) { log.warn("Reminder maintenance will retry for {} ({})", id, e.getClass().getSimpleName()); }
    }
}
