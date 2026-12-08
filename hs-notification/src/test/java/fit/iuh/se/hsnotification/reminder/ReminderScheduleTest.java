package fit.iuh.se.hsnotification.reminder;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReminderScheduleTest {
    @Test void nextTimeUsesLocalZoneAndSelectedDays() {
        assertEquals(Instant.parse("2026-12-09T01:00:00Z"), ReminderSchedule.next(LocalTime.of(8,0),
            "Asia/Ho_Chi_Minh", ReminderSchedule.mask(Set.of(1,3)), Instant.parse("2026-12-07T02:00:00Z")));
    }
    @Test void equalTimeMovesToNextWeek() {
        Instant now = Instant.parse("2026-12-07T01:00:00Z");
        assertEquals(now.plus(Duration.ofDays(7)), ReminderSchedule.next(LocalTime.of(8,0), "Asia/Ho_Chi_Minh", 1, now));
    }
    @Test void dstGapMovesForward() {
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), ReminderSchedule.next(LocalTime.of(2,30),
            "America/New_York", 64, Instant.parse("2026-03-08T05:00:00Z")));
    }
    @Test void dstOverlapDoesNotRepeatTheSameLocalDay() {
        assertEquals(Instant.parse("2026-11-08T06:30:00Z"), ReminderSchedule.next(LocalTime.of(1,30),
            "America/New_York", 64, Instant.parse("2026-11-01T05:45:00Z")));
    }
    @Test void invalidSchedulesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ReminderSchedule.mask(Set.of()));
        assertThrows(IllegalArgumentException.class, () -> ReminderSchedule.mask(Set.of(0,8)));
        assertThrows(IllegalArgumentException.class, () -> ReminderSchedule.next(LocalTime.of(8,0,1), "UTC", 127, Instant.now()));
        assertThrows(DateTimeException.class, () -> ReminderSchedule.next(LocalTime.NOON, "Not/AZone", 127, Instant.now()));
    }
}

