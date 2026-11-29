-- Bookings are confirmed instantly when the slot is free; there is no "pending / awaiting clinic confirmation" state.
-- PAYMENT_PENDING: an online-payment booking holding its slot for a few minutes while the patient pays.

-- Existing requests that were waiting for the clinic keep their slot and become confirmed.
UPDATE appointments SET status = 'CONFIRMED' WHERE status = 'PENDING';

ALTER TABLE appointments DROP CONSTRAINT ck_appointments_status;
ALTER TABLE appointments ADD CONSTRAINT ck_appointments_status
    CHECK (status IN ('PAYMENT_PENDING', 'CONFIRMED', 'CANCELLED', 'COMPLETED'));

-- How the consultation fee is paid. Offers (first visit, treatment) apply only to ONLINE payments.
ALTER TABLE appointments
    ADD COLUMN payment_method      VARCHAR(20)   NOT NULL DEFAULT 'AT_CLINIC',
    ADD COLUMN payment_status      VARCHAR(20)   NOT NULL DEFAULT 'UNPAID',
    ADD COLUMN amount_paid         NUMERIC(10, 2),
    ADD COLUMN razorpay_order_id   VARCHAR(64),
    ADD COLUMN razorpay_payment_id VARCHAR(64),
    ADD COLUMN paid_at             TIMESTAMP WITH TIME ZONE,
    ADD COLUMN payment_expires_at  TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT ck_appointments_payment_method CHECK (payment_method IN ('ONLINE', 'AT_CLINIC')),
    ADD CONSTRAINT ck_appointments_payment_status CHECK (payment_status IN ('UNPAID', 'PAID', 'REFUNDED', 'REFUND_DUE'));
CREATE UNIQUE INDEX ux_appointments_razorpay_order ON appointments (razorpay_order_id);
CREATE INDEX idx_appointments_payment_expiry ON appointments (status, payment_expires_at);

-- Razorpay credentials (single row, id = 1), managed in Admin -> Settings -> Online payments.
CREATE TABLE payment_settings (
    id                      BIGINT        PRIMARY KEY,
    enabled                 BOOLEAN       NOT NULL DEFAULT FALSE,
    razorpay_key_id         VARCHAR(100),
    razorpay_key_secret     VARCHAR(200),
    razorpay_webhook_secret VARCHAR(200),
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL
);
INSERT INTO payment_settings (id, enabled, updated_at) VALUES (1, FALSE, CURRENT_TIMESTAMP);

-- The "Appointment received" WhatsApp message no longer has a moment to be sent.
DELETE FROM whatsapp_templates WHERE purpose = 'APPOINTMENT_RECEIVED';
