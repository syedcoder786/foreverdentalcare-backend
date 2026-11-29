package com.clinic.controller;

import com.clinic.dto.PatientDtos.PatientAppointmentResponse;
import com.clinic.dto.PatientDtos.PatientBookingRequest;
import com.clinic.dto.PatientDtos.PatientProfileRequest;
import com.clinic.dto.PatientDtos.PatientProfileResponse;
import com.clinic.dto.response.ApiResponse;
import com.clinic.dto.response.BookingConfirmationResponse;
import com.clinic.security.PatientPrincipal;
import com.clinic.dto.PaymentDtos.PaymentCheckout;
import com.clinic.dto.PaymentDtos.VerifyPaymentRequest;
import com.clinic.enums.AppointmentStatus;
import com.clinic.service.AppointmentPaymentService;
import com.clinic.service.AppointmentService;
import com.clinic.service.PatientProfileService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** The signed-in patient's own profile and appointments (ROLE_PATIENT). */
@RestController
@RequestMapping("/api/patient")
@RequiredArgsConstructor
public class PatientController {

    private final PatientProfileService profileService;
    private final AppointmentService appointmentService;
    private final AppointmentPaymentService paymentService;

    @GetMapping("/me")
    public ApiResponse<PatientProfileResponse> me(@AuthenticationPrincipal PatientPrincipal patient) {
        return ApiResponse.ok(profileService.get(patient.id()));
    }

    @PutMapping("/me")
    public ApiResponse<PatientProfileResponse> updateMe(@AuthenticationPrincipal PatientPrincipal patient,
                                                        @Valid @RequestBody PatientProfileRequest request) {
        return ApiResponse.ok("Profile saved", profileService.update(patient.id(), request));
    }

    @GetMapping("/appointments")
    public ApiResponse<List<PatientAppointmentResponse>> appointments(@AuthenticationPrincipal PatientPrincipal patient) {
        return ApiResponse.ok(appointmentService.listForPatient(patient.id()));
    }

    @PostMapping("/appointments")
    public ResponseEntity<ApiResponse<BookingConfirmationResponse>> book(@AuthenticationPrincipal PatientPrincipal patient,
                                                                         @Valid @RequestBody PatientBookingRequest request) {
        BookingConfirmationResponse result = appointmentService.requestForPatient(patient.id(), request);
        String message = result.checkout() != null
                ? "Slot held. Complete the payment to confirm your appointment."
                : "Your appointment is confirmed.";
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(message, result));
    }

    // ---------- online payment of a held booking ----------

    /** Re-opens Razorpay Checkout for a booking that is still awaiting payment. */
    @PostMapping("/appointments/{id}/payment/checkout")
    public ApiResponse<PaymentCheckout> checkout(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable Long id) {
        return ApiResponse.ok(paymentService.resumeCheckout(patient.id(), id));
    }

    /** Razorpay Checkout success: the server checks the signature and confirms the appointment. */
    @PostMapping("/appointments/{id}/payment/verify")
    public ApiResponse<BookingConfirmationResponse> verify(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable Long id,
                                                           @Valid @RequestBody VerifyPaymentRequest request) {
        BookingConfirmationResponse result = paymentService.verify(patient.id(), id, request);
        return ApiResponse.ok(result.status() == AppointmentStatus.CONFIRMED
                ? "Payment received. Your appointment is confirmed." : "Payment received.", result);
    }

    /** Keep the slot and pay everything at the clinic instead (offers are removed). */
    @PostMapping("/appointments/{id}/payment/pay-at-clinic")
    public ApiResponse<BookingConfirmationResponse> payAtClinic(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable Long id) {
        return ApiResponse.ok("Your appointment is confirmed. Pay at the clinic.", paymentService.payAtClinic(patient.id(), id));
    }

    /** Give up a booking that is awaiting payment; its slot is released at once. */
    @PostMapping("/appointments/{id}/payment/cancel")
    public ApiResponse<Void> cancelHold(@AuthenticationPrincipal PatientPrincipal patient, @PathVariable Long id) {
        paymentService.cancelHold(patient.id(), id);
        return ApiResponse.ok("Booking cancelled", null);
    }
}
