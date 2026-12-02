-- Rename the clinic to match its WhatsApp display name: "Forever Dental Care" -> "Forever Dental And Health Care".
-- The new name does not contain the old one, so running this again changes nothing.

UPDATE clinic_settings SET
    clinic_name        = REPLACE(clinic_name, 'Forever Dental Care', 'Forever Dental And Health Care'),
    address            = REPLACE(address, 'Forever Dental Care', 'Forever Dental And Health Care'),
    footer_description = REPLACE(footer_description, 'Forever Dental Care', 'Forever Dental And Health Care');

UPDATE doctors SET
    short_bio = REPLACE(short_bio, 'Forever Dental Care', 'Forever Dental And Health Care'),
    biography = REPLACE(biography, 'Forever Dental Care', 'Forever Dental And Health Care')
WHERE short_bio LIKE '%Forever Dental Care%' OR biography LIKE '%Forever Dental Care%';

UPDATE page_seo SET
    meta_description = REPLACE(meta_description, 'Forever Dental Care', 'Forever Dental And Health Care')
WHERE meta_description LIKE '%Forever Dental Care%';

UPDATE website_sections SET
    title = REPLACE(title, 'Forever Dental Care', 'Forever Dental And Health Care'),
    body  = REPLACE(body, 'Forever Dental Care', 'Forever Dental And Health Care')
WHERE title LIKE '%Forever Dental Care%' OR body LIKE '%Forever Dental Care%';
