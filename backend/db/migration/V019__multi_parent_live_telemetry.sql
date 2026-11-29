-- Store the same Kids telemetry independently for every authorized Parent link.
-- The parent key prevents one Parent's view from overwriting another's record.
ALTER TABLE kids_live_telemetry DROP CONSTRAINT kids_live_telemetry_pkey;
ALTER TABLE kids_live_telemetry ADD CONSTRAINT kids_live_telemetry_pkey
    PRIMARY KEY (kids_device_id, parent_device_id);
CREATE INDEX idx_kids_live_telemetry_parent
    ON kids_live_telemetry(parent_device_id, kids_device_id);
