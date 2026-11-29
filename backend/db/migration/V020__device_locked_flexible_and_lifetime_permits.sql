-- Flexible paid plans and Owner-only lifetime permits.
ALTER TABLE subscription_plans
    ADD COLUMN IF NOT EXISTS is_public BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS is_lifetime_plan BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now();

ALTER TABLE subscription_plans
    ADD CONSTRAINT subscription_plans_duration_max CHECK (
        (duration_unit = 'MINUTES' AND duration_value BETWEEN 60 AND 1051200) OR
        (duration_unit = 'HOURS' AND duration_value BETWEEN 1 AND 17520) OR
        (duration_unit = 'DAYS' AND duration_value BETWEEN 1 AND 730) OR
        (duration_unit = 'MONTHS' AND duration_value BETWEEN 1 AND 24) OR
        (duration_unit = 'YEARS' AND duration_value BETWEEN 1 AND 2)
    );

ALTER TABLE permits
    ALTER COLUMN payment_order_id DROP NOT NULL,
    ALTER COLUMN expires_at DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS is_lifetime BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS issued_by_owner BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS device_fingerprint_snapshot VARCHAR(128);

ALTER TABLE permits
    ADD CONSTRAINT permits_lifetime_expiry_consistency
    CHECK ((is_lifetime = TRUE AND expires_at IS NULL AND payment_order_id IS NULL)
        OR (is_lifetime = FALSE AND expires_at IS NOT NULL));

CREATE INDEX IF NOT EXISTS idx_permits_parent_kids_active
    ON permits(parent_device_id, kids_device_id, expires_at)
    WHERE revoked_at IS NULL;

CREATE TABLE IF NOT EXISTS lifetime_access_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    parent_device_id UUID NOT NULL REFERENCES app_devices(id),
    kids_device_id UUID NOT NULL REFERENCES app_devices(id),
    pairing_session_id UUID NOT NULL REFERENCES pairing_sessions(id),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at TIMESTAMPTZ,
    reviewed_by VARCHAR(80),
    permit_id UUID UNIQUE REFERENCES permits(id),
);

CREATE TABLE IF NOT EXISTS permit_renewal_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    previous_permit_id UUID NOT NULL REFERENCES permits(id),
    replacement_permit_id UUID NOT NULL REFERENCES permits(id),
    payment_order_id UUID NOT NULL UNIQUE REFERENCES payment_orders(id),
    renewed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_lifetime_request_one_pending
    ON lifetime_access_requests(parent_device_id,kids_device_id) WHERE status='PENDING';

CREATE INDEX IF NOT EXISTS idx_lifetime_requests_pending
    ON lifetime_access_requests(requested_at) WHERE status='PENDING';

-- Device and Parent IDs on a Permit are immutable: re-activation on another device
-- must be a new verified purchase/Owner approval, never a transfer.
CREATE OR REPLACE FUNCTION prevent_permit_device_transfer() RETURNS trigger AS $$
BEGIN
    IF NEW.kids_device_id <> OLD.kids_device_id OR NEW.parent_device_id <> OLD.parent_device_id THEN
        RAISE EXCEPTION 'PERMIT_DEVICE_BINDING_IMMUTABLE';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_permit_device_transfer_guard ON permits;
CREATE TRIGGER trg_permit_device_transfer_guard
    BEFORE UPDATE ON permits
    FOR EACH ROW EXECUTE FUNCTION prevent_permit_device_transfer();
