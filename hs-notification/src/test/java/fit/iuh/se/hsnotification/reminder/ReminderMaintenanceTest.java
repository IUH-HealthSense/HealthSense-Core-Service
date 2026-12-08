package fit.iuh.se.hsnotification.reminder;
import fit.iuh.se.hsnotification.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReminderMaintenanceTest {
    @Mock MeasurementReminderRepository reminders;
    @Mock ReminderOccurrenceRepository occurrences;
    @Mock MeasurementReminderService service;
    @Mock EntityManager entityManager;
    @InjectMocks ReminderMaintenance maintenance;
    final UUID id = UUID.randomUUID(), occurrenceId = UUID.randomUUID();
    final Long user = 42L;

    @Test void overdueScheduleCreatesOneInternalSlotAndAdvancesNextRun() {
        Instant old = Instant.now().minus(Duration.ofDays(3));
        var reminder = MeasurementReminder.builder().id(id).userId(user).title("Morning").localTime(LocalTime.NOON)
            .timezone(MeasurementReminderService.TIMEZONE).weekdays(127).enabled(true).nextRunAt(old).build();
        when(reminders.findById(id)).thenReturn(Optional.of(reminder));
        when(service.activeMember(user,true)).thenReturn(true);
        maintenance.schedule(id);
        ArgumentCaptor<ReminderOccurrence> saved = ArgumentCaptor.forClass(ReminderOccurrence.class);
        verify(occurrences).save(saved.capture());
        assertEquals(old,saved.getValue().getScheduledAt());
        assertEquals("UNREAD",saved.getValue().getStatus());
        assertTrue(reminder.getNextRunAt().isAfter(Instant.now()));
        maintenance.schedule(id); verify(occurrences,times(1)).save(any());
    }
    @Test void futureSnoozeCannotAdvanceEarly() {
        var occurrence = snoozed(Instant.now().plusSeconds(300));
        maintenance.snooze(occurrenceId);
        assertEquals("SNOOZED",occurrence.getStatus());assertEquals(0,occurrence.getRound());
        verifyNoInteractions(reminders);
    }
    @Test void dueSnoozeAdvancesRoundWithoutChangingTheOriginalSlot() {
        var occurrence = snoozed(Instant.now().minusSeconds(1));
        when(reminders.findById(id)).thenReturn(Optional.of(MeasurementReminder.builder().id(id).enabled(true).build()));
        Instant original = occurrence.getScheduledAt();
        maintenance.snooze(occurrenceId);
        assertEquals("UNREAD",occurrence.getStatus());assertEquals(1,occurrence.getRound());
        assertEquals(original,occurrence.getScheduledAt());
    }
    @Test void disabledScheduleCancelsSnooze() {
        var occurrence = snoozed(Instant.now().minusSeconds(1));
        when(reminders.findById(id)).thenReturn(Optional.of(MeasurementReminder.builder().id(id).enabled(false).build()));
        maintenance.snooze(occurrenceId);
        assertEquals("CANCELLED",occurrence.getStatus());
    }
    private ReminderOccurrence snoozed(Instant until) {
        var occurrence = ReminderOccurrence.builder().id(occurrenceId).userId(user).reminderId(id)
            .scheduledAt(Instant.now().minusSeconds(600)).status("SNOOZED").round(0).snoozeUntil(until).build();
        when(occurrences.findById(occurrenceId)).thenReturn(Optional.of(occurrence));
        when(service.activeMember(user,true)).thenReturn(true);
        return occurrence;
    }
}

