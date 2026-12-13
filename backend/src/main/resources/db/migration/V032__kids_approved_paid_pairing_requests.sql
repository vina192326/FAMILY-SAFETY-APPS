CREATE TABLE IF NOT EXISTS pairing_requests (
    id UUID PRIMARY KEY,
    parent_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    kids_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','APPROVED','REJECTED','EXPIRED')),
    expires_at TIMESTAMPTZ NOT NULL,
    pairing_session_id UUID UNIQUE REFERENCES pairing_sessions(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    responded_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS pairing_requests_kids_pending_idx
    ON pairing_requests(kids_device_id, created_at) WHERE status='PENDING';
CREATE INDEX IF NOT EXISTS pairing_requests_parent_idx
    ON pairing_requests(parent_device_id, created_at DESC);
