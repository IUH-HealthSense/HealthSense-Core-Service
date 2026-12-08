package fit.iuh.se.hsnotification.reminder;

import java.time.*;
import java.util.Set;

public final class ReminderSchedule {
    private ReminderSchedule() {}

    public static int mask(Set<Integer> days) {
        if (days == null || days.isEmpty() || days.stream().anyMatch(d -> d == null || d < 1 || d > 7))
            throw new IllegalArgumentException("Choose weekdays from 1 (Monday) to 7 (Sunday)");
        return days.stream().mapToInt(d -> 1 << (d - 1)).reduce(0, (a,b) -> a | b);
    }

    // Exactly one occurrence per local date, including a DST overlap. A DST gap moves forward.
    public static Instant next(LocalTime time, String timezone, int days, Instant after) {
        if (time == null || time.getSecond() != 0 || time.getNano() != 0 || days < 1 || days > 127)
            throw new IllegalArgumentException("Invalid schedule");
        ZoneId zone = ZoneId.of(timezone);
        LocalDate date = after.atZone(zone).toLocalDate();
        for (int i = 0; i <= 7; i++) {
            LocalDate candidate = date.plusDays(i);
            Instant run = candidate.atTime(time).atZone(zone).toInstant();
            if ((days & (1 << (candidate.getDayOfWeek().getValue() - 1))) != 0 && run.isAfter(after)) return run;
        }
        throw new IllegalArgumentException("No next reminder");
    }
}
