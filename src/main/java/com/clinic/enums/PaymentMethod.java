package com.clinic.enums;

/** How the patient pays the consultation fee. Offers apply only to ONLINE payments. */
public enum PaymentMethod {
    /** Consultation fee paid on the website (Razorpay) at booking time. */
    ONLINE,
    /** Everything is paid at the clinic; no offers. */
    AT_CLINIC
}
