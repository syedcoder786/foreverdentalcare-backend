package com.clinic.enums;

/** State of an appointment's online payment. */
public enum PaymentStatus {
    /** Nothing paid online (pay at clinic, or an online payment not completed yet). */
    UNPAID,
    /** Consultation fee paid online. */
    PAID,
    /** Paid, then refunded automatically (the payment arrived after the slot was released). */
    REFUNDED,
    /** Paid but the automatic refund failed: refund it from the Razorpay dashboard. */
    REFUND_DUE
}
