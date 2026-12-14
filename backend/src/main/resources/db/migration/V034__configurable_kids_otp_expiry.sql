CREATE TABLE IF NOT EXISTS kids_otp_expiry_settings (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton = TRUE),
    expiry_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    duration_value INTEGER NOT NULL DEFAULT 10 CHECK (duration_value BETWEEN 1 AND 525600),
    duration_unit VARCHAR(16) NOT NULL DEFAULT 'MINUTES' CHECK (duration_unit IN ('MINUTES','HOURS','DAYS','MONTHS')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO kids_otp_expiry_settings(singleton, expiry_enabled, duration_value, duration_unit)
VALUES (TRUE, TRUE, 10, 'MINUTES')
ON CONFLICT (singleton) DO NOTHING;

ALTER TABLE pairing_otps ALTER COLUMN expires_at DROP NOT NULL;
