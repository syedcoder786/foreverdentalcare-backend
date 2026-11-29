-- Treatment prices are hidden for now: clear every treatment's fee ("discussed at consultation").
-- Offers (offer_discount_percent / offer_start_date / offer_end_date) are kept and still apply as a percentage.
-- Appointments already booked keep the fee they were given.
UPDATE services SET consultation_fee = NULL;
