package fit.iuh.se.hsnotification.repository;

import fit.iuh.se.hsnotification.reminder.MeasurementReminder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.*;
import java.time.Instant;
import java.util.*;

public interface MeasurementReminderRepository extends JpaRepository<MeasurementReminder, UUID> {
    List<MeasurementReminder> findByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long userId);
    long countByUserIdAndDeletedAtIsNull(Long userId);
    @Query("select r.id from MeasurementReminder r where r.enabled = true and r.deletedAt is null and r.nextRunAt <= :now order by r.nextRunAt")
    List<UUID> findDue(Instant now, Pageable pageable);
}

