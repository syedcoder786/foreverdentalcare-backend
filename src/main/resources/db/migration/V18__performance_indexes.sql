-- Indexes matched to the queries the app actually runs (see the repositories). Portable SQL: runs on PostgreSQL and H2.

-- Specialty pages / "doctors in this specialty": the join table's PK leads with doctor_id, so lookups by specialty scanned it.
CREATE INDEX IF NOT EXISTS idx_doctor_specialties_specialty ON doctor_specialties (specialty_id);

-- Patient's appointment history (profile, admin patient view) is ordered by date, time.
-- Supersedes idx_appointments_patient (same leading column).
CREATE INDEX IF NOT EXISTS idx_appointments_patient_date ON appointments (patient_id, appointment_date, appointment_time);
DROP INDEX IF EXISTS idx_appointments_patient;

-- Admin appointment list / calendars filter and sort by date then time. Supersedes idx_appointments_date.
CREATE INDEX IF NOT EXISTS idx_appointments_date_time ON appointments (appointment_date, appointment_time);
DROP INDEX IF EXISTS idx_appointments_date;

-- A doctor's upcoming blocked dates (schedule editor, availability over a range).
CREATE INDEX IF NOT EXISTS idx_doctor_blocked_dates_doctor_date ON doctor_blocked_dates (doctor_id, block_date);

-- Admin patient list is sorted newest first.
CREATE INDEX IF NOT EXISTS idx_patients_created ON patients (created_at);

-- Nightly cleanup jobs delete by age / expiry.
CREATE INDEX IF NOT EXISTS idx_otp_challenges_created ON otp_challenges (created_at);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_expires ON refresh_tokens (expires_at);
CREATE INDEX IF NOT EXISTS idx_patient_refresh_tokens_expires ON patient_refresh_tokens (expires_at);
