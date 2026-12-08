package fit.iuh.se.hsnotification.reminder;

import fit.iuh.se.hsnotification.repository.*;
import fit.iuh.se.hsshared.advice.entity.AppException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class MobileReminderActionServiceTest {
    @Mock MeasurementReminderService service;
    @Mock MeasurementReminderRepository reminders;
    @Mock ReminderOccurrenceRepository occurrences;
    @InjectMocks MobileReminderActionService mobile;
    final Long user = 42L;
    final UUID reminderId = UUID.randomUUID(), occurrenceId = UUID.randomUUID();
    final Instant due = Instant.now().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60);
    @BeforeEach void account() { when(service.activeMember(user,true)).thenReturn(true); }
    MeasurementReminder reminder() {
        var reminder = MeasurementReminder.builder().id(reminderId).userId(user).title("Morning").enabled(true).weekdays(127)
                .localTime(due.atZone(ZoneId.of(MeasurementReminderService.TIMEZONE)).toLocalTime())
                .updatedAt(due.minusSeconds(3600)).nextRunAt(due).build();
        when(reminders.findById(reminderId)).thenReturn(Optional.of(reminder)); return reminder;
    }
    MobileReminderActionService.Action input(String action, int round, Instant at) {
        return new MobileReminderActionService.Action(reminderId,due,round,action,at);
    }
    ReminderOccurrence existing(String status, int round) {
        var occurrence = ReminderOccurrence.builder().id(occurrenceId).userId(user).reminderId(reminderId)
                .scheduledAt(due).status(status).round(round).build();
        when(occurrences.findByReminderIdAndScheduledAt(reminderId,due)).thenReturn(Optional.of(occurrence)); return occurrence;
    }
    @Test void alarmActionBeforeSchedulerMaterializesOnceAndAdvancesSchedule() {
        var reminder = reminder();
        when(occurrences.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        mobile.apply(user,input("SEEN",0,Instant.now()));
        ArgumentCaptor<ReminderOccurrence> saved = ArgumentCaptor.forClass(ReminderOccurrence.class);
        verify(occurrences).save(saved.capture()); assertEquals(due,saved.getValue().getScheduledAt());
        assertEquals(user,saved.getValue().getUserId()); assertTrue(reminder.getNextRunAt().isAfter(Instant.now()));
        verify(service).actAt(eq(user),eq(saved.getValue().getId()),eq("SEEN"),eq(0),any());
    }
    @Test void offlineActionKeepsOriginalTimestamp() {
        reminder(); existing("UNREAD",0);
        Instant clicked = due.plusSeconds(10);
        mobile.apply(user,input("SNOOZE",0,clicked));
        verify(service).actAt(user,occurrenceId,"SNOOZE",0,clicked);
        verify(occurrences,never()).save(any());
    }
    @Test void anotherAccountsScheduleIsNotAccessible() {
        reminder().setUserId(999L);
        assertThrows(AppException.class,() -> mobile.apply(user,input("SEEN",0,Instant.now())));
        verifyNoInteractions(occurrences);
    }
    @Test void cannotFabricateADueSlotAfterScheduleWasEdited() {
        reminder().setUpdatedAt(due.plusSeconds(1));
        assertThrows(AppException.class,() -> mobile.apply(user,input("SEEN",0,Instant.now())));
        verify(occurrences,never()).save(any());
    }
    @Test void dueSnoozeCanBeAcknowledgedBeforeSchedulerTick() {
        reminder(); var occurrence = existing("SNOOZED",0); occurrence.setSnoozeUntil(due.plusSeconds(1));
        mobile.apply(user,input("SEEN",1,Instant.now()));
        assertEquals("UNREAD",occurrence.getStatus()); assertEquals(1,occurrence.getRound());
        verify(service).actAt(eq(user),eq(occurrenceId),eq("SEEN"),eq(1),any());
    }
    @Test void replayedSnoozeDoesNotAdvanceRoundOrChangeDeadline() {
        reminder(); var occurrence = existing("SNOOZED",1);
        Instant clicked = Instant.now().minusSeconds(5), until = clicked.plusSeconds(600);
        occurrence.setSnoozeUntil(until);
        mobile.apply(user,input("SNOOZE",1,clicked));
        assertEquals(1,occurrence.getRound()); assertEquals(until,occurrence.getSnoozeUntil());
    }
    @Test void fabricatedFutureActionIsRejected() {
        assertThrows(AppException.class,() -> mobile.apply(user,input("SEEN",0,Instant.now().plusSeconds(120))));
        verifyNoInteractions(reminders,occurrences);
    }
    @Test void staleActionsCannotResurrectCancelledHistory() {
        reminder(); var occurrence = existing("CANCELLED",0);
        mobile.apply(user,input("SNOOZE",0,Instant.now()));
        assertEquals("CANCELLED",occurrence.getStatus()); assertEquals(0,occurrence.getRound());
    }
}
