-- Per Parent/Kids pair device access, so one device action never changes other links.
CREATE TABLE IF NOT EXISTS parent_kids_device_controls (
    parent_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    kids_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
    device_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
        CHECK (device_status IN ('ACTIVE','SUSPENDED','BLOCKED','REMOVED')),
    enabled_features JSONB NOT NULL DEFAULT '["LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS"]'::jsonb,
    note VARCHAR(240),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by VARCHAR(80) NOT NULL DEFAULT 'OWNER',
    PRIMARY KEY(parent_device_id,kids_device_id)
);
CREATE INDEX IF NOT EXISTS idx_parent_kids_device_controls_kids
    ON parent_kids_device_controls(kids_device_id,device_status);
