-- Remove an access toggle that had no configured push-delivery implementation.
-- Android notification permission remains visible in the 20-step OS permission report.
DELETE FROM kids_access_grants WHERE capability='SAFETY_NOTIFICATIONS';
ALTER TABLE kids_access_grants
  DROP CONSTRAINT IF EXISTS kids_access_grants_capability_check;
ALTER TABLE kids_access_grants
  ADD CONSTRAINT kids_access_grants_capability_check
  CHECK (capability IN ('LOCATION','APP_USAGE','DEVICE_STATUS','LOCATION_HISTORY'));
