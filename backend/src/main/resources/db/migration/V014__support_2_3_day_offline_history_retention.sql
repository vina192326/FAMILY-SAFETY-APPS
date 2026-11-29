ALTER TABLE parent_history_preferences
  DROP CONSTRAINT IF EXISTS parent_history_preferences_offline_retention_hours_check;

ALTER TABLE parent_history_preferences
  ADD CONSTRAINT parent_history_preferences_offline_retention_hours_check
  CHECK (offline_retention_hours IN (24, 48, 72, 168));
