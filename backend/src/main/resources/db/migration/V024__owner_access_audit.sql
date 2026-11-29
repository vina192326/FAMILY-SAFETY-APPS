-- Durable audit trail for Owner account and feature access decisions.
CREATE TABLE IF NOT EXISTS owner_access_audit (
    id BIGSERIAL PRIMARY KEY,
    actor VARCHAR(32) NOT NULL DEFAULT 'OWNER',
    action VARCHAR(48) NOT NULL,
    target_type VARCHAR(24) NOT NULL,
    parent_device_id UUID REFERENCES app_devices(id),
    kids_device_id UUID REFERENCES app_devices(id),
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_owner_access_audit_parent_created
    ON owner_access_audit(parent_device_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_owner_access_audit_kids_created
    ON owner_access_audit(kids_device_id, created_at DESC);
