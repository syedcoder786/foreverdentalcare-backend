package com.clinic.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/** Online payment (Razorpay) DTOs. */
public final class PaymentDtos {

    private PaymentDtos() {
    }

    public record PaymentSettingsResponse(
            boolean enabled,
            String razorpayKeyId,
            boolean keySecretSet,
            /** Last 4 characters of the saved secret, so admins can tell which one is stored. */
            String keySecretLast4,
            boolean webhookSecretSet,
            /** Switched on and has keys: patients can pay online. */
            boolean ready,
            boolean testMode,
            Instant updatedAt
    ) {
    }

    public record PaymentSettingsRequest(
            boolean enabled,

            @Size(max = 100)
            @Pattern(regexp = "^$|^rzp_(test|live)_[A-Za-z0-9]+$", message = "Key ID looks like rzp_test_... or rzp_live_...")
            String razorpayKeyId,

            /** New secret. Leave empty to keep the saved one. */
            @Size(max = 200) @Pattern(regexp = "^\\S*$", message = "The key secret must not contain spaces")
            String razorpayKeySecret,

            /** New webhook secret. Leave empty to keep the saved one. */
            @Size(max = 200) @Pattern(regexp = "^\\S*$", message = "The webhook secret must not contain spaces")
            String razorpayWebhookSecret
    ) {
    }

    /** Whether the booking page offers "Pay online". */
    public record PublicPaymentConfig(boolean onlinePaymentEnabled) {
    }

    /** Everything the browser needs to open Razorpay Checkout for a held booking. */
    public record PaymentCheckout(
            Long appointmentId,
            String keyId,
            String orderId,
            /** Paise. */
            long amount,
            String currency,
            /** The held slot is released at this time if payment isn't completed. */
            Instant expiresAt,
            String clinicName,
            String description,
            String prefillName,
            String prefillPhone,
            String prefillEmail
    ) {
    }

    public record VerifyPaymentRequest(
            @NotBlank String razorpayOrderId,
            @NotBlank String razorpayPaymentId,
            @NotBlank String razorpaySignature
    ) {
    }
}
