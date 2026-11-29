package com.clinic.service;

import com.clinic.dto.PaymentDtos.PaymentCheckout;
import com.clinic.dto.PaymentDtos.VerifyPaymentRequest;
import com.clinic.dto.response.BookingConfirmationResponse;
import com.clinic.entity.Appointment;
import com.clinic.entity.PaymentSettings;
import com.clinic.enums.AppointmentStatus;
import com.clinic.enums.PaymentMethod;
import com.clinic.enums.PaymentStatus;
import com.clinic.enums.TemplatePurpose;
import com.clinic.exception.BusinessException;
import com.clinic.exception.ResourceNotFoundException;
import com.clinic.exception.ServiceUnavailableException;
import com.clinic.exception.SlotUnavailableException;
import com.clinic.mapper.AppointmentMapper;
import com.clinic.payment.RazorpayClient;
import com.clinic.repository.AppointmentRepository;
import com.clinic.repository.DoctorRepository;
import com.clinic.whatsapp.AppointmentMessageEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Online payment of the consultation fee (Razorpay) for website bookings.
 * <ol>
 *   <li>Booking with "Pay online" holds the slot as PAYMENT_PENDING for {@link #HOLD} and creates a Razorpay order
 *       for the consultation fee after the first-visit discount.</li>
 *   <li>The browser opens Razorpay Checkout; on success it sends the signed result to {@link #verify}. The Razorpay
 *       webhook ({@link #handleWebhook}) does the same server-to-server, for patients who close the page right after
 *       paying. Both are idempotent.</li>
 *   <li>A verified payment confirms the appointment. If the hold had already ended and the slot was taken meanwhile,
 *       the payment is refunded automatically.</li>
 *   <li>The patient can instead switch to "Pay at clinic" (confirmed, offers removed) or give up the slot.</li>
 *   <li>Holds that are not paid are released by {@link #releaseExpiredHolds}.</li>
 * </ol>
 * Lock order everywhere: the doctor's row, then the appointment's row (same as booking and rescheduling).
 */
@Slf4j
@Service
public class AppointmentPaymentService {

    /** How long an online-payment booking keeps its slot while the patient pays. */
    public static final Duration HOLD = Duration.ofMinutes(10);
    /** Extra time before a hold is released, so a payment completed at the last second still confirms. */
    private static final Duration GRACE = Duration.ofMinutes(2);

    private final AppointmentRepository repository;
    private final DoctorRepository doctorRepository;
    private final ScheduleEngine scheduleEngine;
    private final PaymentSettingsService settingsService;
    private final ClinicSettingsService clinicSettings;
    private final RazorpayClient razorpay;
    private final AppointmentMapper mapper;
    private final ApplicationEventPublisher events;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;

    public AppointmentPaymentService(AppointmentRepository repository, DoctorRepository doctorRepository,
                                     ScheduleEngine scheduleEngine, PaymentSettingsService settingsService,
                                     ClinicSettingsService clinicSettings, RazorpayClient razorpay,
                                     AppointmentMapper mapper, ApplicationEventPublisher events, AuditService audit,
                                     ObjectMapper objectMapper, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.doctorRepository = doctorRepository;
        this.scheduleEngine = scheduleEngine;
        this.settingsService = settingsService;
        this.clinicSettings = clinicSettings;
        this.razorpay = razorpay;
        this.mapper = mapper;
        this.events = events;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public static Instant holdUntil() {
        return Instant.now().plus(HOLD);
    }

    /**
     * Creates the Razorpay order for a held booking (once) and returns the checkout details. Called inside the booking
     * transaction: if Razorpay can't be reached the whole booking is rolled back.
     */
    public PaymentCheckout openCheckout(Appointment a) {
        PaymentSettings s = settingsService.load();
        if (!s.isReady()) {
            throw new ServiceUnavailableException("Online payment is not available right now. Please choose Pay at clinic.");
        }
        if (a.getRazorpayOrderId() == null) {
            try {
                String orderId = razorpay.createOrder(s, paise(a.consultationPayable()), "appt_" + a.getId(),
                        Map.of("appointment_id", String.valueOf(a.getId())));
                a.setRazorpayOrderId(orderId);
                repository.saveAndFlush(a);
            } catch (RazorpayClient.RazorpayException ex) {
                log.warn("Razorpay order for appointment {} failed: {}", a.getId(), ex.getMessage());
                throw new ServiceUnavailableException(
                        "We couldn't start the online payment. Please try again, or choose Pay at clinic.");
            }
        }
        return checkout(a, s);
    }

    /** Re-opens checkout for the patient's own held booking (e.g. after closing the payment window). */
    @Transactional
    public PaymentCheckout resumeCheckout(Long patientId, Long appointmentId) {
        Appointment a = lockOwned(patientId, appointmentId);
        requireHeld(a);
        return openCheckout(a);
    }

    /** Checkout success callback from the browser. */
    @Transactional
    public BookingConfirmationResponse verify(Long patientId, Long appointmentId, VerifyPaymentRequest r) {
        Appointment a = lockOwned(patientId, appointmentId);
        PaymentSettings s = settingsService.load();
        if (a.getRazorpayOrderId() == null || !a.getRazorpayOrderId().equals(r.razorpayOrderId())) {
            throw new BusinessException("This payment does not belong to this booking.");
        }
        if (!s.isConfigured() || !RazorpayClient.validPaymentSignature(
                r.razorpayOrderId(), r.razorpayPaymentId(), r.razorpaySignature(), s.getRazorpayKeySecret())) {
            log.warn("Invalid Razorpay signature for appointment {}", appointmentId);
            throw new BusinessException("We couldn't verify this payment. If money was deducted, please contact the clinic.");
        }
        return mapper.toConfirmation(recordPayment(a, r.razorpayPaymentId(), s));
    }

    /** The patient keeps the slot but pays everything at the clinic: confirmed, offers removed. */
    @Transactional
    public BookingConfirmationResponse payAtClinic(Long patientId, Long appointmentId) {
        Appointment a = lockOwned(patientId, appointmentId);
        if (a.getStatus() == AppointmentStatus.CONFIRMED) {
            return mapper.toConfirmation(a);
        }
        if (expiredHold(a)) {
            // The hold ran out: keep the booking only if nobody has taken the slot since.
            if (!slotStillFree(a)) {
                throw new SlotUnavailableException();
            }
        } else if (a.getStatus() != AppointmentStatus.PAYMENT_PENDING) {
            throw new BusinessException("This booking can no longer be changed.");
        }
        a.setPaymentMethod(PaymentMethod.AT_CLINIC);
        a.setFirstVisitDiscountPercent(null);
        a.setTreatmentDiscountPercent(null);
        a.setPaymentExpiresAt(null);
        a.changeStatus(AppointmentStatus.CONFIRMED);
        Appointment saved = repository.saveAndFlush(a);
        events.publishEvent(new AppointmentMessageEvent(saved.getId(), TemplatePurpose.APPOINTMENT_CONFIRMED));
        return mapper.toConfirmation(saved);
    }

    /** The patient gives up a held booking: the slot is released at once. */
    @Transactional
    public void cancelHold(Long patientId, Long appointmentId) {
        Appointment a = lockOwned(patientId, appointmentId);
        if (a.getStatus() == AppointmentStatus.PAYMENT_PENDING) {
            a.changeStatus(AppointmentStatus.CANCELLED);
            a.setPaymentExpiresAt(null);
            repository.saveAndFlush(a);
        }
    }

    /**
     * Razorpay webhook (events payment.captured / order.paid). Configure it in the Razorpay dashboard with the same
     * secret as in Admin -> Settings.
     */
    @Transactional
    public void handleWebhook(String rawBody, String signature) {
        PaymentSettings s = settingsService.load();
        String secret = s.getRazorpayWebhookSecret();
        if (secret == null || secret.isBlank()) {
            throw new BusinessException("Webhook secret is not set in Admin -> Settings -> Online payments");
        }
        if (!RazorpayClient.validWebhookSignature(rawBody, signature, secret)) {
            log.warn("Razorpay webhook with an invalid signature ignored");
            throw new BusinessException("Invalid signature");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new BusinessException("Invalid JSON");
        }
        String event = root.path("event").asText("");
        if (!event.equals("payment.captured") && !event.equals("order.paid")) {
            return;
        }
        JsonNode payment = root.path("payload").path("payment").path("entity");
        String orderId = payment.path("order_id").asText(null);
        String paymentId = payment.path("id").asText(null);
        if (orderId == null || paymentId == null) {
            return;
        }
        Long appointmentId = repository.findIdByRazorpayOrderId(orderId).orElse(null);
        if (appointmentId == null) {
            log.info("Razorpay webhook for unknown order {} ignored", orderId);
            return;
        }
        recordPayment(lockById(appointmentId), paymentId, s);
    }

    /** Releases online-payment holds whose time (plus a short grace period) has run out. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void releaseExpiredHolds() {
        List<Long> ids = repository.findExpiredPaymentHolds(Instant.now().minus(GRACE));
        for (Long id : ids) {
            try {
                tx.executeWithoutResult(status -> {
                    Appointment a = lockById(id);
                    if (a.getStatus() == AppointmentStatus.PAYMENT_PENDING) {
                        // paymentExpiresAt is kept: it marks "released because time ran out" (see expiredHold).
                        a.changeStatus(AppointmentStatus.CANCELLED);
                        repository.saveAndFlush(a);
                        log.info("Payment hold for appointment {} expired; slot released", id);
                    }
                });
            } catch (Exception ex) {
                log.warn("Could not release payment hold {}: {}", id, ex.getMessage());
            }
        }
    }

    // ---------- internals ----------

    /**
     * Records a verified payment on a locked appointment. Idempotent per payment id.
     * Confirms a held booking; revives an expired hold if its slot is still free; otherwise refunds.
     */
    private Appointment recordPayment(Appointment a, String paymentId, PaymentSettings s) {
        if (paymentId.equals(a.getRazorpayPaymentId())) {
            return a;
        }
        if (a.getPaymentStatus() != PaymentStatus.UNPAID) {
            // A second payment for the same booking (e.g. paid twice in two tabs): give it back.
            refundExtra(a, paymentId, s);
            return a;
        }
        boolean confirm = switch (a.getStatus()) {
            case PAYMENT_PENDING -> true;
            // Only a hold that simply ran out is revived; one cancelled by the patient or the clinic is refunded.
            case CANCELLED -> expiredHold(a) && slotStillFree(a);
            // Switched to pay at clinic (or otherwise settled) before this payment arrived.
            case CONFIRMED, COMPLETED -> false;
        };
        BigDecimal amount = a.consultationPayable();
        a.setRazorpayPaymentId(paymentId);
        a.setAmountPaid(amount);
        a.setPaidAt(Instant.now());
        a.setPaymentStatus(PaymentStatus.PAID);
        if (confirm) {
            a.changeStatus(AppointmentStatus.CONFIRMED);
            a.setPaymentExpiresAt(null);
            Appointment saved = repository.saveAndFlush(a);
            audit.record("PAYMENT", "Appointment", a.getId(), "Paid online " + amount + " (" + paymentId + ")");
            events.publishEvent(new AppointmentMessageEvent(saved.getId(), TemplatePurpose.APPOINTMENT_CONFIRMED));
            return saved;
        }
        try {
            razorpay.refund(s, paymentId, paise(amount));
            a.setPaymentStatus(PaymentStatus.REFUNDED);
            audit.record("REFUND", "Appointment", a.getId(), "Late payment " + paymentId + " refunded automatically");
        } catch (RazorpayClient.RazorpayException ex) {
            a.setPaymentStatus(PaymentStatus.REFUND_DUE);
            audit.record("REFUND", "Appointment", a.getId(), "Late payment " + paymentId
                    + " could not be refunded automatically: refund it from the Razorpay dashboard (" + ex.getMessage() + ")");
        }
        return repository.saveAndFlush(a);
    }

    private void refundExtra(Appointment a, String paymentId, PaymentSettings s) {
        try {
            razorpay.refund(s, paymentId, paise(a.consultationPayable()));
            audit.record("REFUND", "Appointment", a.getId(), "Duplicate payment " + paymentId + " refunded automatically");
        } catch (RazorpayClient.RazorpayException ex) {
            audit.record("REFUND", "Appointment", a.getId(), "Duplicate payment " + paymentId
                    + " could not be refunded automatically: refund it from the Razorpay dashboard (" + ex.getMessage() + ")");
        }
    }

    /** Whether a released (cancelled) appointment's time is still bookable. Caller holds the doctor's lock. */
    private boolean slotStillFree(Appointment a) {
        try {
            scheduleEngine.requireBookable(a.getDoctor(), a.getAppointmentDate(), a.getAppointmentTime(),
                    a.getService().getEstimatedDuration(), a.getId());
            return true;
        } catch (SlotUnavailableException | BusinessException ex) {
            return false;
        }
    }

    /** Released by {@link #releaseExpiredHolds} (not cancelled by the patient or staff, who clear the expiry). */
    private static boolean expiredHold(Appointment a) {
        return a.getStatus() == AppointmentStatus.CANCELLED && a.getPaymentMethod() == PaymentMethod.ONLINE
                && a.getPaymentStatus() == PaymentStatus.UNPAID && a.getPaymentExpiresAt() != null;
    }

    private void requireHeld(Appointment a) {
        if (a.getStatus() == AppointmentStatus.CONFIRMED) {
            throw new BusinessException("This appointment is already confirmed.");
        }
        if (a.getStatus() != AppointmentStatus.PAYMENT_PENDING
                || (a.getPaymentExpiresAt() != null && a.getPaymentExpiresAt().isBefore(Instant.now()))) {
            throw new BusinessException("The time to pay for this booking has run out. Please book again.");
        }
    }

    private Appointment lockOwned(Long patientId, Long appointmentId) {
        if (!repository.existsByIdAndPatientId(appointmentId, patientId)) {
            throw new ResourceNotFoundException("Appointment", appointmentId);
        }
        return lockById(appointmentId);
    }

    /** Locks the doctor, then the appointment, and returns the appointment with fresh state. */
    private Appointment lockById(Long appointmentId) {
        Long doctorId = repository.findDoctorIdById(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment", appointmentId));
        doctorRepository.findByIdForUpdate(doctorId);
        return repository.findByIdForUpdate(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment", appointmentId));
    }

    private PaymentCheckout checkout(Appointment a, PaymentSettings s) {
        return new PaymentCheckout(
                a.getId(),
                s.getRazorpayKeyId(),
                a.getRazorpayOrderId(),
                paise(a.consultationPayable()),
                "INR",
                a.getPaymentExpiresAt(),
                clinicSettings.getSettings().getClinicName(),
                "Consultation with " + a.getDoctor().getFullName(),
                a.getPatient().getFullName(),
                a.getPatient().getPhone(),
                a.getPatient().getEmail());
    }

    static long paise(BigDecimal rupees) {
        return rupees.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
