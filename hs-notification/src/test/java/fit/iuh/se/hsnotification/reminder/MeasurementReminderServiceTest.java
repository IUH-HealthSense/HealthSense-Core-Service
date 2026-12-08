package fit.iuh.se.hsnotification.reminder;
import fit.iuh.se.hsnotification.repository.*;
import fit.iuh.se.hsuser.entity.UserAccount;
import fit.iuh.se.hsuser.entity.enums.*;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import fit.iuh.se.hsshared.advice.entity.AppException;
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
class MeasurementReminderServiceTest {
    @Mock MeasurementReminderRepository reminders;
    @Mock ReminderOccurrenceRepository occurrences;
    @Mock UserAccountRepository accounts;
    @InjectMocks MeasurementReminderService service;
    final Long user = 42L;
    final UUID id = UUID.randomUUID(), occurrenceId = UUID.randomUUID();
    @BeforeEach void account() {
        when(accounts.findByIdForUpdate(user)).thenReturn(Optional.of(UserAccount.builder()
            .id(user).role(UserRole.MEMBER).status(AccountStatus.ACTIVE).build()));
    }
    ReminderOccurrence occurrence(String status, int round) {
        var item = ReminderOccurrence.builder().id(occurrenceId).reminderId(id).userId(user)
            .title("Morning").scheduledAt(Instant.now()).status(status).round(round).build();
        when(occurrences.findById(occurrenceId)).thenReturn(Optional.of(item));
        return item;
    }
    @Test void snoozeIsTenMinutesAndRepeatedClickDoesNotExtendIt() {
        var item = occurrence("UNREAD", 0);
        when(reminders.findById(id)).thenReturn(Optional.of(MeasurementReminder.builder().id(id).userId(user).enabled(true).build()));
        Instant before = Instant.now();
        service.actAt(user, occurrenceId, "SNOOZE", 0,Instant.now());
        Instant snooze = item.getSnoozeUntil();
        assertEquals("SNOOZED", item.getStatus());
        assertTrue(!snooze.isBefore(before.plusSeconds(600)) && snooze.isBefore(Instant.now().plusSeconds(601)));
        service.actAt(user, occurrenceId, "SNOOZE", 0,Instant.now()); assertEquals(snooze, item.getSnoozeUntil());
    }
    @Test void staleRoundCannotMarkNewReminderSeen() {
        var item = occurrence("UNREAD", 2);
        service.actAt(user, occurrenceId, "SEEN", 1,Instant.now()); assertEquals("UNREAD", item.getStatus()); verifyNoInteractions(reminders);
    }
    @Test void seenAcknowledgesWithoutChangingMeasurementData() {
        var item = occurrence("UNREAD", 0);
        service.actAt(user, occurrenceId, "SEEN", 0,Instant.now()); assertEquals("SEEN", item.getStatus()); assertNotNull(item.getSeenAt());
        verifyNoInteractions(reminders);
    }
    @Test void anotherUsersOccurrenceIsHidden() {
        var item = occurrence("UNREAD", 0); item.setUserId(999L);
        assertThrows(AppException.class, () -> service.actAt(user, occurrenceId, "SEEN", 0,Instant.now()));
    }
    @Test void cancelledOccurrenceCannotBeRevived() {
        var item = occurrence("CANCELLED", 0);
        service.actAt(user, occurrenceId, "SNOOZE", 0,Instant.now()); assertEquals("CANCELLED", item.getStatus()); assertNull(item.getSnoozeUntil());
    }
    @Test void deletionKeepsHistoryButCancelsPendingAndSnoozedReminders() {
        var reminder = MeasurementReminder.builder().id(id).userId(user).enabled(true).build();
        when(reminders.findById(id)).thenReturn(Optional.of(reminder));
        var item = ReminderOccurrence.builder().id(occurrenceId).status("SNOOZED").build();
        when(occurrences.findByReminderIdAndStatusIn(eq(id), anyCollection())).thenReturn(List.of(item));
        service.delete(user,id);
        assertFalse(reminder.isEnabled()); assertNotNull(reminder.getDeletedAt());
        assertEquals("CANCELLED", item.getStatus());
        verify(occurrences, never()).delete(any()); verify(reminders, never()).delete(any());
    }
    @Test void creationIsBoundedPerAccount() {
        when(reminders.countByUserIdAndDeletedAtIsNull(user)).thenReturn(20L);
        assertThrows(AppException.class, () -> service.save(user,null,
            new MeasurementReminderService.ScheduleInput("Morning", LocalTime.NOON,Set.of(1),true)));
        verify(reminders,never()).save(any());
    }
    @Test void rejectsMissingTimeAndBlankName() {
        assertThrows(AppException.class, () -> service.save(user,null,
            new MeasurementReminderService.ScheduleInput(" ", LocalTime.NOON,Set.of(1),true)));
        assertThrows(AppException.class, () -> service.save(user,null,
            new MeasurementReminderService.ScheduleInput("Morning", null,Set.of(1),true)));
        verify(reminders,never()).save(any());
    }
    @Test void newSchedulesAlwaysUseVietnamTime() {
        when(reminders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service.save(user,null,new MeasurementReminderService.ScheduleInput("Morning",LocalTime.of(8,0),Set.of(1),true));
        ArgumentCaptor<MeasurementReminder> saved = ArgumentCaptor.forClass(MeasurementReminder.class);
        verify(reminders).save(saved.capture());
        assertEquals("Asia/Ho_Chi_Minh",saved.getValue().getTimezone());
        assertEquals(LocalTime.of(8,0),saved.getValue().getNextRunAt().atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalTime());
    }
    @Test void inactiveAccountCannotWrite() {
        when(accounts.findByIdForUpdate(user)).thenReturn(Optional.of(UserAccount.builder()
            .id(user).role(UserRole.MEMBER).status(AccountStatus.INACTIVE).build()));
        assertThrows(AppException.class, () -> service.delete(user,id)); verifyNoInteractions(reminders);
    }
}

