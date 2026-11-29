package com.clinic.controller;

import com.clinic.dto.PaymentDtos.PaymentSettingsRequest;
import com.clinic.dto.PaymentDtos.PaymentSettingsResponse;
import com.clinic.dto.response.ApiResponse;
import com.clinic.service.PaymentSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Razorpay credentials for online consultation-fee payments (Admin -> Settings). */
@RestController
@RequestMapping("/api/admin/settings/payments")
@RequiredArgsConstructor
public class AdminPaymentController {

    private final PaymentSettingsService service;

    @GetMapping
    public ApiResponse<PaymentSettingsResponse> get() {
        return ApiResponse.ok(service.get());
    }

    @PutMapping
    public ApiResponse<PaymentSettingsResponse> update(@Valid @RequestBody PaymentSettingsRequest request) {
        return ApiResponse.ok("Payment settings saved", service.update(request));
    }

    /** Checks the saved keys with Razorpay. */
    @PostMapping("/test")
    public ApiResponse<Void> test() {
        return ApiResponse.ok(service.test(), null);
    }
}
