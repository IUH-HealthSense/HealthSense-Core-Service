-- Existing schedules keep their chosen clock time, interpreted in Vietnam from now on.
UPDATE reminder_push_deliveries d SET status = 'CANCELLED'
FROM reminder_occurrences o JOIN measurement_reminders r ON r.id = o.reminder_id
WHERE d.occurrence_id = o.id AND d.status = 'PENDING' AND r.timezone <> 'Asia/Ho_Chi_Minh';

UPDATE reminder_occurrences o SET status = 'CANCELLED'
FROM measurement_reminders r
WHERE o.reminder_id = r.id AND o.status IN ('UNREAD', 'SNOOZED') AND r.timezone <> 'Asia/Ho_Chi_Minh';

UPDATE measurement_reminders r SET
    timezone = 'Asia/Ho_Chi_Minh',
    next_run_at = (
        SELECT MIN(((CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + g.day_offset + r.local_time)
            AT TIME ZONE 'Asia/Ho_Chi_Minh')
        FROM generate_series(0, 7) AS g(day_offset)
        WHERE (r.weekdays & (1 << (EXTRACT(ISODOW FROM
            (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + g.day_offset)::integer - 1))) <> 0
          AND (((CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + g.day_offset + r.local_time)
            AT TIME ZONE 'Asia/Ho_Chi_Minh') > CURRENT_TIMESTAMP
    ),
    updated_at = CURRENT_TIMESTAMP
WHERE r.timezone <> 'Asia/Ho_Chi_Minh';

ALTER TABLE measurement_reminders ADD CONSTRAINT chk_reminder_vietnam_timezone
    CHECK (timezone = 'Asia/Ho_Chi_Minh');
