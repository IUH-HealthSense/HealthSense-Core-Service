-- Web only configures schedules. Internal mobile occurrence state remains for snooze/idempotency.
DROP TABLE reminder_push_deliveries;
DROP TABLE web_push_subscriptions;
ALTER INDEX idx_reminder_history RENAME TO idx_reminder_mobile_state;
