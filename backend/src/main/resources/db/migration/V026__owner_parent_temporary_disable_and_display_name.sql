ALTER TABLE parent_access_controls
    ADD COLUMN IF NOT EXISTS display_name VARCHAR(100),
    ADD COLUMN IF NOT EXISTS suspended_until TIMESTAMPTZ;
