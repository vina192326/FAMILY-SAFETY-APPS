ALTER TABLE parent_kids_device_controls
    ALTER COLUMN enabled_features SET DEFAULT '["LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS","BACKGROUND_SYNC"]'::jsonb;
UPDATE parent_kids_device_controls
SET enabled_features = enabled_features || '["BACKGROUND_SYNC"]'::jsonb
WHERE enabled_features = '["LIVE_LOCATION","LOCATION_HISTORY","APP_USAGE","DEVICE_STATUS","SAFETY_ALERTS"]'::jsonb;
