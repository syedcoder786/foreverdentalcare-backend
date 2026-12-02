package com.clinic.entity;

import com.clinic.enums.AppointmentStatus;
import com.clinic.enums.PaymentMethod;
import com.clinic.enums.PaymentStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

@Entity
@Table(name = "appointments")
@Getter
@Setter
@NoArgsConstructor
public class Appointment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "patient_id", nullable = false)
    private Patient patient;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_id", nullable = false)
    private DentalService service;

    /** Each appointment belongs to exactly one doctor's calendar. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "doctor_id", nullable = false)
    private Doctor doctor;

    /** Clinic-local date. */
    @Column(name = "appointment_date", nullable = false)
    private LocalDate appointmentDate;

    /** Clinic-local start time. */
    @Column(name = "appointment_time", nullable = false)
    private LocalTime appointmentTime;

    /** Clinic-local end time (exclusive). The appointment occupies [appointmentTime, endTime) in the doctor's calendar. */
    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Enumerated(EnumType.STRING)
    @Setter(AccessLevel.NONE)
    @Column(nullable = false, length = 20)
    private AppointmentStatus status = AppointmentStatus.CONFIRMED;

    @Column(length = 1000)
    private String message;

    /** Doctor's consultation fee at booking time. Null = discussed at consultation. */
    @Column(name = "consultation_fee", precision = 10, scale = 2)
    private BigDecimal consultationFee;

    /** Set while this appointment carries the online first-visit discount (see FirstVisitOfferService). */
    @Column(name = "first_visit_discount_percent")
    private Integer firstVisitDiscountPercent;

    /** Treatment's own fee at booking time. Null = discussed at consultation. */
    @Column(name = "treatment_fee", precision = 10, scale = 2)
    private BigDecimal treatmentFee;

    /** Treatment offer percent, when an offer covered the appointment date at booking (or reschedule) time. */
    @Column(name = "treatment_discount_percent")
    private Integer treatmentDiscountPercent;

    /** Booked by the patient on the website (only these can carry the first-visit discount). */
    @Column(name = "online_booking", nullable = false)
    private boolean onlineBooking;

    /** ONLINE: consultation fee paid on the website (offers apply). AT_CLINIC: everything paid at the visit. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 20)
    private PaymentMethod paymentMethod = PaymentMethod.AT_CLINIC;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    private PaymentStatus paymentStatus = PaymentStatus.UNPAID;

    /** Amount charged online (consultation fee after the first-visit discount). */
    @Column(name = "amount_paid", precision = 10, scale = 2)
    private BigDecimal amountPaid;

    @Column(name = "razorpay_order_id", length = 64)
    private String razorpayOrderId;

    @Column(name = "razorpay_payment_id", length = 64)
    private String razorpayPaymentId;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** While PAYMENT_PENDING: when the held slot is released if the payment hasn't been completed. */
    @Column(name = "payment_expires_at")
    private Instant paymentExpiresAt;

    /**
     * TRUE while the appointment occupies its slot, NULL when cancelled. (Its unique constraint was dropped in V20:
     * slots may be shared, and one-patient-per-slot is now an optional rule enforced in AppointmentService.)
     */
    @Setter(AccessLevel.NONE)
    @Column(name = "slot_active")
    private Boolean slotActive = Boolean.TRUE;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Total payable: consultation and treatment fees after their discounts. Null when neither fee is known. */
    public BigDecimal finalFee() {
        if (consultationFee == null && treatmentFee == null) {
            return null;
        }
        return discounted(consultationFee, firstVisitDiscountPercent).add(discounted(treatmentFee, treatmentDiscountPercent));
    }

    /** Consultation fee after the first-visit discount: what an online payment charges. Zero when there's no fee. */
    public BigDecimal consultationPayable() {
        return discounted(consultationFee, firstVisitDiscountPercent);
    }

    public boolean isPaidOnline() {
        return paymentStatus == PaymentStatus.PAID;
    }

    /** Fee after a percent discount, rounded to the whole rupee (same rounding as the website). */
    public static BigDecimal discounted(BigDecimal fee, Integer percent) {
        if (fee == null) {
            return BigDecimal.ZERO;
        }
        if (percent == null) {
            return fee;
        }
        return fee.multiply(BigDecimal.valueOf(100L - percent))
                .divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP);
    }

    /** Changes status and keeps the slot-occupancy flag consistent. Transition rules are enforced by the service layer. */
    public void changeStatus(AppointmentStatus newStatus) {
        this.status = newStatus;
        this.slotActive = newStatus.occupiesSlot() ? Boolean.TRUE : null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
