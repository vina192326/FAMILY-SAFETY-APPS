-- Prevent a bank/UPI transaction reference from being claimed by multiple Parent devices.
CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_submissions_transaction_global
    ON payment_submissions (lower(transaction_id));
