package fit.iuh.se.hsnotification.reminder;

import fit.iuh.se.hsnotification.repository.*;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import fit.iuh.se.hsuser.entity.enums.*;
import fit.iuh.se.hsuser.repository.UserAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service @RequiredArgsConstructor
public class MeasurementReminderService {
    public static final String TIMEZONE = "Asia/Ho_Chi_Minh";
    private final MeasurementReminderRepository reminders;
    private final ReminderOccurrenceRepository occurrences;
    private final UserAccountRepository accounts;

    public record ScheduleInput(String title, LocalTime time, Set<Integer> weekdays, boolean enabled) {}
    public record ScheduleView(UUID id, String title, LocalTime time, Set<Integer> weekdays,
                               boolean enabled, Instant nextRunAt) {
        static ScheduleView from(MeasurementReminder r) {
            Set<Integer> days = new TreeSet<>();
            for (int d = 1; d <= 7; d++) if ((r.getWeekdays() & (1 << (d-1))) != 0) days.add(d);
            return new ScheduleView(r.getId(), r.getTitle(), r.getLocalTime(), days,
                    r.isEnabled(), r.isEnabled() ? r.getNextRunAt() : null);
        }
    }
    public record MobileState(List<ScheduleView> schedules, List<ReminderOccurrence> states, List<ReminderOccurrence> due) {}

    @Transactional(readOnly=true)
    public List<ScheduleView> list(Long userId) {
        requireMember(userId, false);
        return reminders.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId).stream().map(ScheduleView::from).toList();
    }

    @Transactional
    public ScheduleView save(Long userId, UUID id, ScheduleInput input) {
        requireMember(userId, true);
        var reminder = id == null ? new MeasurementReminder() : ownedReminder(userId, id);
        if (id == null && reminders.countByUserIdAndDeletedAtIsNull(userId) >= 20)
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.reminder-limit");
        int mask;
        Instant now = Instant.now();
        Instant next;
        try {
            if (input == null || input.title() == null || input.title().isBlank() || input.title().strip().length() > 100)
                throw new IllegalArgumentException();
            mask = ReminderSchedule.mask(input.weekdays());
            next = ReminderSchedule.next(input.time(), TIMEZONE, mask, now);
        } catch (IllegalArgumentException | DateTimeException e) { throw new AppException(ErrorCode.INVALID_PARAMETER); }
        if (id == null) {
            reminder.setId(UUID.randomUUID()); reminder.setUserId(userId); reminder.setCreatedAt(now);
        } else cancelQueued(reminder.getId());
        reminder.setTitle(input.title().strip()); reminder.setLocalTime(input.time());
        reminder.setTimezone(TIMEZONE); reminder.setWeekdays(mask); reminder.setEnabled(input.enabled());
        reminder.setNextRunAt(next); reminder.setUpdatedAt(now);
        return ScheduleView.from(reminders.save(reminder));
    }

    @Transactional
    public void delete(Long userId, UUID id) {
        requireMember(userId, true);
        var reminder = ownedReminder(userId, id);
        reminder.setDeletedAt(Instant.now()); reminder.setEnabled(false); reminder.setUpdatedAt(Instant.now());
        cancelQueued(id);
    }

    @Transactional(readOnly=true)
    public MobileState mobileState(Long userId) {
        requireMember(userId, false);
        Instant now = Instant.now();
        var states = occurrences.findForMobileSync(userId, now.minusSeconds(7 * 86400L), PageRequest.of(0, 200));
        var due = states.stream().filter(o -> {
            Instant at = o.getSnoozeUntil() == null ? o.getScheduledAt() : o.getSnoozeUntil();
            return "UNREAD".equals(o.getStatus()) && !at.isBefore(now.minusSeconds(900)) && !at.isAfter(now);
        }).limit(20).toList();
        var schedules = reminders.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId).stream().map(ScheduleView::from).toList();
        return new MobileState(schedules, states, due);
    }

    @Transactional
    public ReminderOccurrence actAt(Long userId, UUID id, String action, int round, Instant actionAt) {
        requireMember(userId, true);
        var occurrence = occurrences.findById(id).filter(o -> userId.equals(o.getUserId()))
                .orElseThrow(() -> new AppException(ErrorCode.ENTITY_NOT_FOUND));
        if (!Set.of("SEEN", "SNOOZE").contains(action)) throw new AppException(ErrorCode.INVALID_PARAMETER);
        // Repeated clicks and stale notifications never extend the snooze or revive a cancelled occurrence.
        if (occurrence.getRound() != round || !"UNREAD".equals(occurrence.getStatus())) return occurrence;
        if ("SNOOZE".equals(action)) {
            var reminder = ownedReminder(userId, occurrence.getReminderId());
            if (!reminder.isEnabled()) throw new AppException(ErrorCode.INVALID_PARAMETER);
        }
        if ("SEEN".equals(action)) {
            occurrence.setStatus("SEEN"); occurrence.setSeenAt(actionAt);
        } else {
            occurrence.setStatus("SNOOZED"); occurrence.setSnoozeUntil(actionAt.plusSeconds(600));
        }
        return occurrence;
    }

    // All writers take the same account lock first, also across backend instances.
    boolean activeMember(Long userId, boolean lock) {
        var account = (lock ? accounts.findByIdForUpdate(userId) : accounts.findById(userId))
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        return account.getRole() == UserRole.MEMBER && account.getStatus() == AccountStatus.ACTIVE;
    }

    private void requireMember(Long userId, boolean lock) {
        if (!activeMember(userId, lock)) throw new AppException(ErrorCode.ACCESS_DENIED);
    }

    private MeasurementReminder ownedReminder(Long userId, UUID id) {
        return reminders.findById(id).filter(r -> userId.equals(r.getUserId()) && r.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.ENTITY_NOT_FOUND));
    }

    private void cancelQueued(UUID reminderId) {
        for (var occurrence : occurrences.findByReminderIdAndStatusIn(reminderId, List.of("UNREAD", "SNOOZED"))) {
            // An old notification must not revive a changed/deleted schedule.
            occurrence.setStatus("CANCELLED");
        }
    }
}
