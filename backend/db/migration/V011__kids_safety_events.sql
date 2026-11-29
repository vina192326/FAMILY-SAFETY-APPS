CREATE TABLE kids_safety_events (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  kids_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
  parent_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
  event_type VARCHAR(16) NOT NULL CHECK (event_type IN ('SOS','CHECK_IN')),
  message VARCHAR(240) NOT NULL DEFAULT '',
  latitude DOUBLE PRECISION,
  longitude DOUBLE PRECISION,
  event_state VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK (event_state IN ('OPEN','ACKNOWLEDGED','CANCELLED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  acknowledged_at TIMESTAMPTZ,
  acknowledged_by UUID REFERENCES app_devices(id),
  CHECK ((latitude IS NULL AND longitude IS NULL) OR
         (latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180))
);
CREATE INDEX idx_kids_safety_events_parent_time
  ON kids_safety_events(parent_device_id, created_at DESC);
