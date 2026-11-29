-- Allow one Kids device to be linked to multiple independently revocable Parent devices.
-- Each relationship remains protected by its own verified Permit.
ALTER TABLE device_bindings DROP CONSTRAINT device_bindings_pkey;
ALTER TABLE device_bindings ADD CONSTRAINT device_bindings_pkey
    PRIMARY KEY (kids_device_id, parent_device_id);

CREATE INDEX idx_device_bindings_parent_active
    ON device_bindings(parent_device_id, created_at DESC)
    WHERE revoked_at IS NULL;
CREATE INDEX idx_device_bindings_kids_active
    ON device_bindings(kids_device_id, created_at DESC)
    WHERE revoked_at IS NULL;
