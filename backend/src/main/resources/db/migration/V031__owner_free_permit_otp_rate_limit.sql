-- Rate limit Owner-issued free Permit OTP checks independently of Parent pairing attempts.
CREATE TABLE IF NOT EXISTS owner_free_otp_attempts (
    id BIGSERIAL PRIMARY KEY,
    parent_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS owner_free_otp_attempts_rate_idx
    ON owner_free_otp_attempts(parent_device_id, attempted_at DESC);
