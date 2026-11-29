CREATE TABLE kids_access_grants (
  kids_device_id UUID NOT NULL REFERENCES app_devices(id) ON DELETE CASCADE,
  capability VARCHAR(40) NOT NULL CHECK (capability IN ('LOCATION','APP_USAGE','DEVICE_STATUS','LOCATION_HISTORY','SAFETY_NOTIFICATIONS')),
  duration_code VARCHAR(12) NOT NULL CHECK (duration_code IN ('1H','2H','6H','12H','1D','2D','7D','1M','2M','3M','6M','1Y','2Y','LIFETIME')),
  grant_state VARCHAR(24) NOT NULL CHECK (grant_state IN ('ACTIVE','STOPPED','PENDING_GUARDIAN','EXPIRED','REVOKED')),
  guardian_required BOOLEAN NOT NULL DEFAULT FALSE,
  guardian_approved_at TIMESTAMPTZ,
  granted_at TIMESTAMPTZ,
  expires_at TIMESTAMPTZ,
  stopped_at TIMESTAMPTZ,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  version BIGINT NOT NULL DEFAULT 1,
  PRIMARY KEY (kids_device_id, capability),
  CHECK ((duration_code = 'LIFETIME' AND expires_at IS NULL) OR duration_code <> 'LIFETIME')
);
CREATE INDEX idx_kids_access_grants_expiry ON kids_access_grants(expires_at)
  WHERE grant_state = 'ACTIVE' AND expires_at IS NOT NULL;
