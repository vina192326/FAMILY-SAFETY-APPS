CREATE TABLE razorpay_webhook_events (
  event_id VARCHAR(200) PRIMARY KEY,
  event_type VARCHAR(80) NOT NULL,
  gateway_payment_id VARCHAR(100),
  processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_razorpay_webhook_payment ON razorpay_webhook_events(gateway_payment_id);
