-- Classify AI analysis failures (POOR_SIGNAL, INVALID_DATA, SYSTEM_ERROR)
-- so clients only discard pending local PPG files for non-retryable data/signal errors.
ALTER TABLE health_records
    ADD COLUMN IF NOT EXISTS failure_code VARCHAR(30);
