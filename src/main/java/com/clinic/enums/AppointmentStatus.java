package com.clinic.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Appointment lifecycle. A booking is confirmed as soon as it is made (the slot is checked under a lock), except an
 * online-payment booking, which holds its slot as PAYMENT_PENDING for a few minutes while the patient pays.
 * <pre>
 * PAYMENT_PENDING -> CONFIRMED (payment verified, by the system) | CANCELLED (payment abandoned / expired / by staff)
 * CONFIRMED       -> COMPLETED | CANCELLED
 * COMPLETED, CANCELLED are terminal.
 * </pre>
 * {@link #allowedTransitions()} lists what clinic staff may do; staff can't confirm an unpaid online booking.
 */
public enum AppointmentStatus {
    PAYMENT_PENDING,
    CONFIRMED,
    CANCELLED,
    COMPLETED;

    public Set<AppointmentStatus> allowedTransitions() {
        return switch (this) {
            case PAYMENT_PENDING -> EnumSet.of(CANCELLED);
            case CONFIRMED -> EnumSet.of(COMPLETED, CANCELLED);
            case CANCELLED, COMPLETED -> EnumSet.noneOf(AppointmentStatus.class);
        };
    }

    public boolean canTransitionTo(AppointmentStatus target) {
        return allowedTransitions().contains(target);
    }

    /** Whether an appointment in this status occupies its time slot. */
    public boolean occupiesSlot() {
        return this != CANCELLED;
    }

    public boolean isReschedulable() {
        return this == CONFIRMED;
    }
}
