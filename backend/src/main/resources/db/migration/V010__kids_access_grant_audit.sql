CREATE TABLE kids_access_grant_audit (
  id BIGSERIAL PRIMARY KEY,
  kids_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
  capability VARCHAR(40) NOT NULL,
  actor_device_id UUID NOT NULL REFERENCES app_devices(id),
  actor_role VARCHAR(12) NOT NULL CHECK (actor_role IN ('KIDS','PARENT')),
  action VARCHAR(24) NOT NULL CHECK (action IN ('START','STOP','CHANGE_DURATION','APPROVE')),
  duration_code VARCHAR(12) NOT NULL,
  resulting_state VARCHAR(24) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_kids_access_audit_device_time
  ON kids_access_grant_audit(kids_device_id, created_at DESC);
