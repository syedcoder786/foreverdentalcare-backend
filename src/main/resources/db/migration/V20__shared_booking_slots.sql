-- Booked slots no longer have to disappear: by default several patients may book the same doctor/time
-- (walk-in style, everyone comes to the clinic). Admin -> Settings -> "Reserve slot once booked" turns the old
-- one-patient-per-slot rule back on; it is then enforced by AppointmentService under the doctor's row lock.
ALTER TABLE clinic_settings ADD COLUMN reserve_booked_slots BOOLEAN NOT NULL DEFAULT FALSE;

-- The database can no longer insist on one active appointment per doctor/start time.
ALTER TABLE appointments DROP CONSTRAINT uk_appointments_doctor_active_slot;
