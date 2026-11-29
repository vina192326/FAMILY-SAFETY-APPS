-- Owner-controlled Parent account access and per-feature permissions.
CREATE TABLE IF NOT EXISTS parent_access_controls (
    parent_device_id UUID PRIMARY KEY REFERENCES app_devices(id) ON DELETE CASCADE,
    account_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
        CHECK (account_status IN ('ACTIVE','SUSPENDED','BLOCKED','DELETED')),
    enabled_features JSONB NOT NULL DEFAULT '["PAIRING","PLANS_PAYMENTS","LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","DEVICE_MANAGEMENT","SUPPORT"]'::jsonb,
    note VARCHAR(240),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(80) NOT NULL DEFAULT 'OWNER'
);
CREATE INDEX IF NOT EXISTS idx_parent_access_controls_status
    ON parent_access_controls(account_status);
