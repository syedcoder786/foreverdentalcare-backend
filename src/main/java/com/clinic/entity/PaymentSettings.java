package com.clinic.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Razorpay credentials for online consultation-fee payments (single row, id = 1). */
@Entity
@Table(name = "payment_settings")
@Getter
@Setter
@NoArgsConstructor
public class PaymentSettings {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id = SINGLETON_ID;

    @Column(nullable = false)
    private boolean enabled;

    /** Public key id (rzp_test_... / rzp_live_...); also sent to the browser to open Razorpay Checkout. */
    @Column(name = "razorpay_key_id", length = 100)
    private String razorpayKeyId;

    /** Secret. Never returned by any API; only its last 4 characters are shown to admins. */
    @Column(name = "razorpay_key_secret", length = 200)
    private String razorpayKeySecret;

    /** Secret set on the Razorpay webhook (optional). Never returned by any API. */
    @Column(name = "razorpay_webhook_secret", length = 200)
    private String razorpayWebhookSecret;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public boolean isConfigured() {
        return notBlank(razorpayKeyId) && notBlank(razorpayKeySecret);
    }

    /** Switched on and has keys: patients can pay online. */
    public boolean isReady() {
        return enabled && isConfigured();
    }

    public boolean isTestMode() {
        return razorpayKeyId != null && razorpayKeyId.startsWith("rzp_test_");
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
