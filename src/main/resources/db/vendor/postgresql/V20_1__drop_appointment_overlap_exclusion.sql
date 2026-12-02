-- PostgreSQL-only: drop the overlap exclusion so shared slots (V20) can hold several appointments.
-- When "Reserve slot once booked" is on, overlaps are still prevented by AppointmentService.
ALTER TABLE appointments DROP CONSTRAINT IF EXISTS ex_appointments_doctor_no_overlap;
