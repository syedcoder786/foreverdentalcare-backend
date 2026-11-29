package com.clinic.dto.response;

import com.clinic.dto.PaymentDtos.PaymentCheckout;
import com.clinic.enums.AppointmentStatus;
import com.clinic.enums.PaymentMethod;
import com.clinic.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

/** Returned to the public after submitting an appointment request. Contains no patient personal data. */
public record BookingConfirmationResponse(
        Long referenceId,
        AppointmentStatus status,
        String serviceName,
        String doctorName,
        LocalDate appointmentDate,
        LocalTime appointmentTime,
        LocalTime endTime,
        BigDecimal consultationFee,
        Integer firstVisitDiscountPercent,
        BigDecimal treatmentFee,
        Integer treatmentDiscountPercent,
        BigDecimal finalFee,
        PaymentMethod paymentMethod,
        PaymentStatus paymentStatus,
        /** Amount paid online (consultation fee after the first-visit discount). */
        BigDecimal amountPaid,
        String razorpayPaymentId,
        /** Set while the booking is PAYMENT_PENDING: open Razorpay Checkout with it. */
        PaymentCheckout checkout
) {
}
