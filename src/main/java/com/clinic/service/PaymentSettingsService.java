package com.clinic.service;

import com.clinic.dto.PaymentDtos.PaymentSettingsRequest;
import com.clinic.dto.PaymentDtos.PaymentSettingsResponse;
import com.clinic.entity.PaymentSettings;
import com.clinic.exception.BusinessException;
import com.clinic.payment.RazorpayClient;
import com.clinic.repository.PaymentSettingsRepository;
import com.clinic.util.ValidationPatterns;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Admin management of the Razorpay credentials used for online consultation-fee payments. */
@Service
@RequiredArgsConstructor
public class PaymentSettingsService {

    private final PaymentSettingsRepository repository;
    private final RazorpayClient razorpay;
    private final AuditService audit;

    /** The settings row (created with defaults if missing). */
    @Transactional
    public PaymentSettings load() {
        return repository.findById(PaymentSettings.SINGLETON_ID).orElseGet(() -> repository.save(new PaymentSettings()));
    }

    /** Patients can pay online right now. */
    @Transactional(readOnly = true)
    public boolean onlinePaymentReady() {
        return repository.findById(PaymentSettings.SINGLETON_ID).map(PaymentSettings::isReady).orElse(false);
    }

    @Transactional
    public PaymentSettingsResponse get() {
        return toResponse(load());
    }

    @Transactional
    public PaymentSettingsResponse update(PaymentSettingsRequest r) {
        PaymentSettings s = load();
        String keyId = ValidationPatterns.trimToNull(r.razorpayKeyId());
        boolean keyChanged = keyId != null && !keyId.equals(s.getRazorpayKeyId());
        s.setRazorpayKeyId(keyId);
        String newSecret = ValidationPatterns.trimToNull(r.razorpayKeySecret());
        if (keyChanged && newSecret == null && s.getRazorpayKeySecret() != null) {
            // A secret only works with its own key id (and mode): keeping the old one gives 401 at checkout.
            throw new BusinessException("razorpayKeySecret", "Enter the Key Secret that belongs to the new Key ID");
        }
        if (newSecret != null) {
            s.setRazorpayKeySecret(newSecret);
        }
        String newWebhookSecret = ValidationPatterns.trimToNull(r.razorpayWebhookSecret());
        if (newWebhookSecret != null) {
            s.setRazorpayWebhookSecret(newWebhookSecret);
        }
        if (r.enabled() && !s.isConfigured()) {
            String missing = s.getRazorpayKeyId() == null ? "razorpayKeyId" : "razorpayKeySecret";
            throw new BusinessException(missing, "Enter the Razorpay Key ID and Key Secret before turning online payments on");
        }
        s.setEnabled(r.enabled());
        PaymentSettings saved = repository.save(s);
        audit.record("UPDATE", "PaymentSettings", saved.getId(),
                (saved.isEnabled() ? "Online payments enabled" : "Online payments disabled")
                        + (keyChanged ? ", key id changed" : "")
                        + (newSecret != null ? ", key secret replaced" : "")
                        + (newWebhookSecret != null ? ", webhook secret replaced" : ""));
        return toResponse(saved);
    }

    /** Calls Razorpay with the saved keys so admins can check them. */
    @Transactional
    public String test() {
        PaymentSettings s = load();
        if (!s.isConfigured()) {
            throw new BusinessException("Save the Razorpay Key ID and Key Secret first");
        }
        try {
            razorpay.checkCredentials(s);
        } catch (RazorpayClient.RazorpayException ex) {
            throw new BusinessException("razorpayKeySecret", ex.getMessage());
        }
        audit.record("TEST", "PaymentSettings", s.getId(), "Razorpay credentials checked");
        return "Razorpay accepted these keys" + (s.isTestMode() ? " (test mode: no real money is charged)." : " (live mode).");
    }

    private static PaymentSettingsResponse toResponse(PaymentSettings s) {
        String secret = s.getRazorpayKeySecret();
        boolean secretSet = secret != null && !secret.isBlank();
        String webhook = s.getRazorpayWebhookSecret();
        return new PaymentSettingsResponse(
                s.isEnabled(),
                s.getRazorpayKeyId(),
                secretSet,
                secretSet && secret.length() >= 8 ? secret.substring(secret.length() - 4) : null,
                webhook != null && !webhook.isBlank(),
                s.isReady(),
                s.isTestMode(),
                s.getUpdatedAt());
    }
}
