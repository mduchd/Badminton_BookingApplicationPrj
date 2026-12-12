CREATE SCHEMA IF NOT EXISTS soa_payment;
CREATE TABLE IF NOT EXISTS soa_payment.receipts (
    order_code bigint PRIMARY KEY,
    booking_id bigint NOT NULL UNIQUE,
    amount numeric(12,2) NOT NULL CHECK (amount >= 0),
    outcome text NOT NULL CHECK (outcome IN ('SUCCESS','FAILED','EXPIRED')),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
