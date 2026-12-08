package fit.iuh.se.hsnotification.reminder;

import fit.iuh.se.hsnotification.repository.*;
import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class MobileReminderActionService {
    private final MeasurementReminderService service;
    private final MeasurementReminderRepository reminders;
    private final ReminderOccurrenceRepository occurrences;

    public record Action(@NotNull UUID reminderId, @NotNull Instant scheduledAt, @Min(0) int round,
                         @NotNull @Pattern(regexp="SEEN|SNOOZE") String action, @NotNull Instant actionAt) {}

    @Transactional
    public ReminderOccurrence apply(Long userId, Action action) {
        if (!service.activeMember(userId, true)) throw new AppException(ErrorCode.ACCESS_DENIED);
        Instant now = Instant.now();
        if (action.actionAt().isAfter(now.plusSeconds(30)) || action.actionAt().isBefore(now.minus(7, ChronoUnit.DAYS))
                || action.scheduledAt().isAfter(action.actionAt()) || action.round() < 0)
            throw new AppException(ErrorCode.INVALID_PARAMETER);
        var reminder = reminders.findById(action.reminderId())
                .filter(r -> userId.equals(r.getUserId()) && r.getDeletedAt() == null)
                .orElseThrow(() -> new AppException(ErrorCode.ENTITY_NOT_FOUND));
        var existing = occurrences.findByReminderIdAndScheduledAt(reminder.getId(), action.scheduledAt());
        ReminderOccurrence occurrence;
        if (existing.isPresent()) occurrence = existing.get();
        else {
            // A local alarm may fire before the backend's next scheduler tick. Materialize only a valid due slot.
            var local = action.scheduledAt().atZone(ZoneId.of(MeasurementReminderService.TIMEZONE));
            boolean selectedDay = (reminder.getWeekdays() & (1 << (local.getDayOfWeek().getValue()-1))) != 0;
            if (!reminder.isEnabled() || action.round() != 0 || !selectedDay
                    || !local.toLocalTime().equals(reminder.getLocalTime())
                    || action.scheduledAt().isBefore(reminder.getUpdatedAt()))
                throw new AppException(ErrorCode.INVALID_PARAMETER);
            occurrence = occurrences.save(ReminderOccurrence.builder().id(UUID.randomUUID()).reminderId(reminder.getId())
                    .userId(userId).title(reminder.getTitle()).scheduledAt(action.scheduledAt()).status("UNREAD").round(0).build());
            if (!reminder.getNextRunAt().isAfter(action.scheduledAt()))
                reminder.setNextRunAt(ReminderSchedule.next(reminder.getLocalTime(), MeasurementReminderService.TIMEZONE,
                        reminder.getWeekdays(), now));
        }
        if (action.actionAt().isBefore(occurrence.getScheduledAt())) throw new AppException(ErrorCode.INVALID_PARAMETER);
        // Offline actions keep their original timestamp; reconnecting must not extend a ten-minute snooze.
        if ("SNOOZED".equals(occurrence.getStatus()) && action.round() == occurrence.getRound()+1
                && !occurrence.getSnoozeUntil().isAfter(action.actionAt()) && !occurrence.getSnoozeUntil().isAfter(now)) {
            occurrence.setStatus("UNREAD"); occurrence.setRound(occurrence.getRound()+1);
        }
        if ("UNREAD".equals(occurrence.getStatus()) && occurrence.getRound() == action.round()
                && occurrence.getRound() > 0 && occurrence.getSnoozeUntil() != null
                && action.actionAt().isBefore(occurrence.getSnoozeUntil())) throw new AppException(ErrorCode.INVALID_PARAMETER);
        return service.actAt(userId, occurrence.getId(), action.action(), action.round(), action.actionAt());
    }
}
