package com.clinic.enums;

/** What a WhatsApp message template is used for. */
public enum TemplatePurpose {
    /** Sent to the patient when an appointment is confirmed (right after booking, or once its online payment succeeds). */
    APPOINTMENT_CONFIRMED,
    /** Sent to the clinic's own number (set on the message) whenever an appointment is confirmed. */
    APPOINTMENT_RECEIVED,
    /** Sent when the clinic cancels an appointment. */
    APPOINTMENT_CANCELLED,
    /** Sent when the clinic moves an appointment to another date/time. */
    APPOINTMENT_RESCHEDULED,
    /** Sent when the clinic marks an appointment as completed. */
    APPOINTMENT_COMPLETED,
    /** Promotional campaign sent to all patients. Any number of these can exist. */
    MARKETING;

    public boolean isAutomatic() {
        return this != MARKETING;
    }

    /** Sent to the number saved on the message (the clinic) instead of to the patient. */
    public boolean sentToClinic() {
        return this == APPOINTMENT_RECEIVED;
    }
}
