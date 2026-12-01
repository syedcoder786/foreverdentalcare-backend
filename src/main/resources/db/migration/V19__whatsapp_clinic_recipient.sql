-- Number that receives clinic-side messages (e.g. "Appointment received"); NULL for messages sent to the patient.
ALTER TABLE whatsapp_templates ADD COLUMN recipient_phone VARCHAR(20);
