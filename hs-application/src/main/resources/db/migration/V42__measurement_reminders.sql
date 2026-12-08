CREATE TABLE measurement_reminders (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES user_accounts(id),
    title VARCHAR(100) NOT NULL,
    local_time TIME NOT NULL,
    timezone VARCHAR(100) NOT NULL,
    weekdays INTEGER NOT NULL CHECK (weekdays BETWEEN 1 AND 127),
    enabled BOOLEAN NOT NULL,
    next_run_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ
);
CREATE INDEX idx_reminders_due ON measurement_reminders(next_run_at) WHERE enabled AND deleted_at IS NULL;
CREATE INDEX idx_reminders_user ON measurement_reminders(user_id, created_at);

CREATE TABLE reminder_occurrences (
    id UUID PRIMARY KEY,
    reminder_id UUID NOT NULL REFERENCES measurement_reminders(id),
    user_id BIGINT NOT NULL REFERENCES user_accounts(id),
    title VARCHAR(100) NOT NULL,
    scheduled_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('UNREAD','SEEN','SNOOZED','CANCELLED')),
    round INTEGER NOT NULL DEFAULT 0,
    snooze_until TIMESTAMPTZ,
    seen_at TIMESTAMPTZ,
    UNIQUE(reminder_id, scheduled_at)
);
CREATE INDEX idx_reminder_history ON reminder_occurrences(user_id, scheduled_at DESC);
CREATE INDEX idx_reminder_snooze ON reminder_occurrences(snooze_until) WHERE status = 'SNOOZED';

CREATE TABLE web_push_subscriptions (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES user_accounts(id),
    endpoint VARCHAR(2048) NOT NULL UNIQUE,
    p256dh VARCHAR(128) NOT NULL,
    auth VARCHAR(64) NOT NULL,
    active BOOLEAN NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_push_subscription_user ON web_push_subscriptions(user_id);

CREATE TABLE reminder_push_deliveries (
    id UUID PRIMARY KEY,
    occurrence_id UUID NOT NULL REFERENCES reminder_occurrences(id),
    subscription_id UUID NOT NULL REFERENCES web_push_subscriptions(id),
    user_id BIGINT NOT NULL REFERENCES user_accounts(id),
    round INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','EXPIRED','FAILED','CANCELLED')),
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    UNIQUE(occurrence_id, round, subscription_id)
);
CREATE INDEX idx_reminder_push_pending ON reminder_push_deliveries(next_attempt_at) WHERE status = 'PENDING';
