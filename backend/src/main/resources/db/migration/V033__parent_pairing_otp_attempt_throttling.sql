CREATE TABLE IF NOT EXISTS parent_pairing_otp_attempts (
    id BIGSERIAL PRIMARY KEY,
    parent_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS parent_pairing_otp_attempts_recent_idx
    ON parent_pairing_otp_attempts(parent_device_id, attempted_at DESC);
