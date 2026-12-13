-- Expand Parent account access controls to 20 independently managed app features.
-- Preserve existing choices and enable only the six newly introduced controls for existing accounts.
ALTER TABLE parent_access_controls
    DROP CONSTRAINT IF EXISTS parent_access_controls_account_status_check;

ALTER TABLE parent_access_controls
    ADD CONSTRAINT parent_access_controls_account_status_check
    CHECK (account_status IN ('ACTIVE','SUSPENDED','BLOCKED','BLACKLISTED','DELETED'));

ALTER TABLE parent_access_controls
    ALTER COLUMN enabled_features SET DEFAULT '["PAIRING","PLANS_PAYMENTS","LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","DEVICE_MANAGEMENT","SUPPORT","MULTI_DEVICE_LINKING","MULTIPLE_KIDS_MANAGEMENT","BACKGROUND_SYNC","DEVICE_REPORTS","DEVICE_ACTIVITY_HISTORY","PERMISSION_CENTER","FAMILY_DATA_DASHBOARD","SAFE_PLACES_GEOFENCE","ROUTINES_SCREEN_TIME","DATA_EXPORT","GUARDIAN_MANAGEMENT"]'::jsonb;

UPDATE parent_access_controls
SET enabled_features = (
    SELECT jsonb_agg(DISTINCT feature ORDER BY feature)
    FROM jsonb_array_elements_text(enabled_features || '["PERMISSION_CENTER","FAMILY_DATA_DASHBOARD","SAFE_PLACES_GEOFENCE","ROUTINES_SCREEN_TIME","DATA_EXPORT","GUARDIAN_MANAGEMENT"]'::jsonb) AS features(feature)
)
WHERE account_status <> 'DELETED';

