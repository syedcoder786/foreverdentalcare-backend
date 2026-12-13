package com.clinic.enums;

/** What fills a template placeholder ({{1}}, {{2}}...). Appointment values exist only for appointment messages. */
public enum TemplateParamSource {
    PATIENT_NAME(false),
    PATIENT_FIRST_NAME(false),
    /** Patient's mobile number (useful in messages sent to the clinic). */
    PATIENT_PHONE(false),
    SERVICE_NAME(true),
    DOCTOR_NAME(true),
    APPOINTMENT_DATE(true),
    APPOINTMENT_TIME(true),
    BOOKING_REFERENCE(true),
    /** "Paid online" or "Pay at clinic". */
    PAYMENT_MODE(true),
    /** Amount paid on the website, e.g. "₹200" ("₹0" for pay-at-clinic bookings). */
    AMOUNT_PAID_ONLINE(true),
    /** What is left to pay at the clinic, e.g. "₹1,300" (the full fee for pay-at-clinic bookings). */
    AMOUNT_DUE_AT_CLINIC(true),
    CLINIC_NAME(false),
    CLINIC_PHONE(false),
    CLINIC_ADDRESS(false),
    MAP_LINK(false),
    CLINIC_HOURS(false),
    /** A fixed text typed by the admin (e.g. an offer, a coupon code or a link path). */
    CUSTOM_TEXT(false);

    private final boolean appointmentOnly;

    TemplateParamSource(boolean appointmentOnly) {
        this.appointmentOnly = appointmentOnly;
    }

    public boolean isAppointmentOnly() {
        return appointmentOnly;
    }
}
