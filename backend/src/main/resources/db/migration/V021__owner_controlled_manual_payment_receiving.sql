-- Owner-controlled manual payment receiving configuration and transaction review.
CREATE TABLE IF NOT EXISTS payment_receiving_settings (
    singleton_key BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton_key = TRUE),
    method_type VARCHAR(32) NOT NULL CHECK (method_type IN ('UPI','GOOGLE_PAY_UPI','BANK_ACCOUNT','BUSINESS_BANK_ACCOUNT','QR_CODE')),
    display_name VARCHAR(100) NOT NULL,
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    qr_data_uri TEXT,
    active BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT payment_receiving_qr_check CHECK (
        (method_type = 'QR_CODE' AND qr_data_uri IS NOT NULL) OR
        (method_type <> 'QR_CODE')
    )
);

CREATE TABLE IF NOT EXISTS payment_submissions (
    id UUID PRIMARY KEY,
    parent_device_id UUID NOT NULL REFERENCES app_devices(id),
    kids_device_id UUID NOT NULL REFERENCES app_devices(id),
    pairing_session_id UUID NOT NULL REFERENCES pairing_sessions(id),
    plan_id UUID NOT NULL REFERENCES subscription_plans(id),
    amount_paise BIGINT NOT NULL CHECK (amount_paise > 0),
    currency CHAR(3) NOT NULL DEFAULT 'INR',
    payment_method_snapshot JSONB NOT NULL,
    transaction_id VARCHAR(160) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at TIMESTAMPTZ,
    reviewed_by VARCHAR(80),
    permit_id UUID REFERENCES permits(id),
    UNIQUE(parent_device_id, transaction_id)
);
CREATE INDEX IF NOT EXISTS idx_payment_submissions_status_time
    ON payment_submissions(status, submitted_at DESC);
CREATE INDEX IF NOT EXISTS idx_payment_submissions_parent
    ON payment_submissions(parent_device_id, submitted_at DESC);
