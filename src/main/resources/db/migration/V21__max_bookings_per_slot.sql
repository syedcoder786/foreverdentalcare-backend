-- Cap for shared slots (reserve_booked_slots = FALSE): at most this many patients per doctor/slot.
-- NULL = no limit. Editable in Admin -> Settings -> Booking rules.
ALTER TABLE clinic_settings ADD COLUMN max_bookings_per_slot INTEGER;
