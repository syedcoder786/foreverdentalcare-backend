package com.clinic.service;

import com.clinic.dto.AdminDtos.AdminAppointmentRequest;
import com.clinic.dto.PatientDtos;
import com.clinic.dto.request.AppointmentRequest;
import com.clinic.dto.request.RescheduleRequest;
import com.clinic.dto.response.AppointmentResponse;
import com.clinic.dto.response.BookingConfirmationResponse;
import com.clinic.dto.response.PageResponse;
import com.clinic.entity.Appointment;
import com.clinic.entity.DentalService;
import com.clinic.entity.Doctor;
import com.clinic.entity.Patient;
import com.clinic.enums.AppointmentStatus;
import com.clinic.enums.PaymentMethod;
import com.clinic.enums.PaymentStatus;
import com.clinic.exception.AuthenticationFailedException;
import com.clinic.exception.BusinessException;
import com.clinic.exception.InvalidStatusTransitionException;
import com.clinic.exception.ResourceNotFoundException;
import com.clinic.exception.SlotUnavailableException;
import com.clinic.mapper.AppointmentMapper;
import com.clinic.repository.*;
import com.clinic.util.ValidationPatterns;
import com.clinic.enums.TemplatePurpose;
import com.clinic.whatsapp.AppointmentMessageEvent;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Appointment business logic. Every appointment belongs to exactly one doctor's calendar.
 * <p>
 * Slot sharing is a clinic setting (Admin -> Settings -> "Reserve slot once booked"):
 * <ul>
 *   <li>Off (default): booked slots stay open; many patients may book the same doctor/time.</li>
 *   <li>On: one patient per slot. The doctor's row is locked ({@code SELECT ... FOR UPDATE}) for the transaction, so
 *       concurrent bookings/reschedules for the <em>same</em> doctor run one after another, and under that lock
 *       {@link ScheduleEngine#requireBookable} rejects any time-range overlap with the doctor's non-cancelled
 *       appointments (HTTP 409). Other doctors are unaffected.</li>
 * </ul>
 * Either way requireBookable checks working hours, breaks and blocked time. (The old database-level slot constraints
 * were dropped in V20 so the setting can be switched freely.) Rescheduling moves the appointment's range, which
 * releases the old time in the same transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppointmentService {

    private final AppointmentRepository appointmentRepository;
    private final PatientRepository patientRepository;
    private final DentalServiceRepository serviceRepository;
    private final DoctorRepository doctorRepository;
    private final ScheduleEngine scheduleEngine;
    private final AppointmentMapper mapper;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final FirstVisitOfferService firstVisitOffer;
    private final PaymentSettingsService paymentSettings;
    private final AppointmentPaymentService payments;

    /**
     * Guest booking (no account). Confirmed at once when the slot is free; paid at the clinic, so offers apply only
     * while online payment is not available (see {@link #book}).
     */
    @Transactional
    public BookingConfirmationResponse requestAppointment(AppointmentRequest r) {
        Appointment saved = book(r.doctorId(), r.serviceId(), r.appointmentDate(), r.appointmentTime(),
                r.fullName(), r.phone(), r.email(), r.message(), true, PaymentMethod.AT_CLINIC);
        log.info("Appointment {} booked for doctor {} on {} {}", saved.getId(), saved.getDoctor().getId(),
                saved.getAppointmentDate(), saved.getAppointmentTime());
        return afterBooking(saved);
    }

    /**
     * Booking by a signed-in patient (verified mobile number). Name, phone and email come from their profile.
     * Pay at clinic: confirmed at once. Pay online: the slot is held as PAYMENT_PENDING and the response carries the
     * Razorpay checkout; it is confirmed once the payment is verified.
     */
    @Transactional
    public BookingConfirmationResponse requestForPatient(Long patientId, PatientDtos.PatientBookingRequest r) {
        Patient patient = patientRepository.findById(patientId)
                .orElseThrow(() -> new AuthenticationFailedException("Please sign in again."));
        PaymentMethod method = r.paymentMethod() == null ? PaymentMethod.AT_CLINIC : r.paymentMethod();
        Appointment saved = book(r.doctorId(), r.serviceId(), r.appointmentDate(), r.appointmentTime(),
                patient.getFullName(), patient.getPhone(), patient.getEmail(), r.message(), true, method);
        log.info("Appointment {} booked by patient {} for doctor {} on {} {} ({}, {})", saved.getId(), patientId,
                saved.getDoctor().getId(), saved.getAppointmentDate(), saved.getAppointmentTime(),
                saved.getPaymentMethod(), saved.getStatus());
        return afterBooking(saved);
    }

    private BookingConfirmationResponse afterBooking(Appointment saved) {
        if (saved.getStatus() == AppointmentStatus.PAYMENT_PENDING) {
            return mapper.toConfirmation(saved, payments.openCheckout(saved));
        }
        events.publishEvent(new AppointmentMessageEvent(saved.getId(), TemplatePurpose.APPOINTMENT_CONFIRMED));
        return mapper.toConfirmation(saved);
    }

    /** The signed-in patient's appointments, newest first. */
    @Transactional(readOnly = true)
    public List<PatientDtos.PatientAppointmentResponse> listForPatient(Long patientId) {
        return appointmentRepository.findByPatientIdOrderByAppointmentDateDescAppointmentTimeDesc(patientId).stream()
                .map(a -> new PatientDtos.PatientAppointmentResponse(
                        a.getId(), a.getStatus(), a.getService().getName(), a.getDoctor().getFullName(),
                        a.getDoctor().getSlug(), a.getAppointmentDate(), a.getAppointmentTime(), a.getEndTime(),
                        a.getMessage(), a.getCreatedAt(), a.getConsultationFee(), a.getFirstVisitDiscountPercent(),
                        a.getTreatmentFee(), a.getTreatmentDiscountPercent(), a.finalFee(),
                        a.getPaymentMethod(), a.getPaymentStatus(), a.getAmountPaid(), a.getPaymentExpiresAt()))
                .toList();
    }

    /** Appointment entered by clinic staff (e.g. phone booking). Same slot rules; confirmed at once, paid at the clinic. */
    @Transactional
    public AppointmentResponse createByAdmin(AdminAppointmentRequest r) {
        Appointment saved = book(r.doctorId(), r.serviceId(), r.appointmentDate(), r.appointmentTime(),
                r.fullName(), r.phone(), r.email(), r.message(), false, PaymentMethod.AT_CLINIC);
        audit.record("CREATE", "Appointment", saved.getId(), "Manual booking with " + saved.getDoctor().getFullName()
                + " on " + saved.getAppointmentDate() + " " + saved.getAppointmentTime());
        events.publishEvent(new AppointmentMessageEvent(saved.getId(), TemplatePurpose.APPOINTMENT_CONFIRMED));
        return mapper.toResponse(saved);
    }

    /**
     * Creates the appointment (the slot is checked under the doctor's lock).
     * <p>
     * Offers (first-visit discount, treatment offer) need the consultation fee to be paid online. While online
     * payment can't be used for a booking (switched off in settings, or the doctor has no consultation fee) they apply
     * as before, since there is nothing to pay online.
     * <ul>
     *   <li>ONLINE with an amount to pay: PAYMENT_PENDING, slot held until the payment is verified or the hold ends.</li>
     *   <li>ONLINE with nothing to pay (e.g. 100% first-visit discount): CONFIRMED.</li>
     *   <li>AT_CLINIC: CONFIRMED, no offers.</li>
     * </ul>
     */
    private Appointment book(Long doctorId, Long serviceId, LocalDate date, LocalTime time, String fullName,
                             String phone, String email, String message, boolean online, PaymentMethod requested) {
        DentalService service = serviceRepository.findById(serviceId)
                .filter(s -> s.isActive() && s.getSpecialty().isActive())
                .orElseThrow(() -> new BusinessException("serviceId", "Selected treatment is not available"));

        Long resolvedDoctorId = doctorId != null ? doctorId : singleDoctorFor(service);
        Doctor doctor = doctorRepository.findByIdForUpdate(resolvedDoctorId)
                .filter(Doctor::isActive)
                .orElseThrow(() -> new BusinessException("doctorId", "Selected doctor is not available"));
        if (!doctor.offers(service.getId())) {
            throw new BusinessException("serviceId", doctor.getFullName() + " does not offer " + service.getName());
        }

        LocalTime end = scheduleEngine.requireBookable(doctor, date, time, service.getEstimatedDuration(), null);
        requireNoPatientOverlap(ValidationPatterns.normalizePhone(phone), date, time, end, null);

        Appointment appointment = new Appointment();
        appointment.setPatient(upsertPatient(fullName, phone, email));
        appointment.setService(service);
        appointment.setDoctor(doctor);
        appointment.setAppointmentDate(date);
        appointment.setAppointmentTime(time);
        appointment.setEndTime(end);
        appointment.setMessage(ValidationPatterns.trimToNull(message));
        // Consultation (doctor) and treatment fees are kept apart: each has its own discount.
        appointment.setConsultationFee(doctor.getConsultationFee());
        appointment.setTreatmentFee(service.getConsultationFee());
        appointment.setOnlineBooking(online);

        boolean onlineAvailable = paymentSettings.onlinePaymentReady() && hasFee(doctor.getConsultationFee());
        boolean payOnline = online && onlineAvailable && requested == PaymentMethod.ONLINE;
        if (payOnline || !onlineAvailable) {
            appointment.setTreatmentDiscountPercent(service.offerPercentFor(date));
            firstVisitOffer.applyOnBooking(appointment);
        }
        appointment.setPaymentMethod(payOnline ? PaymentMethod.ONLINE : PaymentMethod.AT_CLINIC);
        if (payOnline && appointment.consultationPayable().signum() > 0) {
            appointment.changeStatus(AppointmentStatus.PAYMENT_PENDING);
            appointment.setPaymentExpiresAt(AppointmentPaymentService.holdUntil());
        } else {
            if (payOnline) {
                // Fully discounted: nothing to charge.
                appointment.setPaymentStatus(PaymentStatus.PAID);
                appointment.setAmountPaid(BigDecimal.ZERO);
            }
            appointment.changeStatus(AppointmentStatus.CONFIRMED);
        }
        return saveGuardingSlot(appointment);
    }

    private static boolean hasFee(BigDecimal fee) {
        return fee != null && fee.signum() > 0;
    }

    /** Backwards compatibility: a booking without doctorId is accepted only when exactly one active doctor offers it. */
    private static Long singleDoctorFor(DentalService service) {
        List<Doctor> doctors = service.getDoctors().stream().filter(Doctor::isActive).toList();
        if (doctors.size() != 1) {
            throw new BusinessException("doctorId", "Please choose a doctor for this treatment");
        }
        return doctors.getFirst().getId();
    }

    @Transactional(readOnly = true)
    public PageResponse<AppointmentResponse> search(String search, AppointmentStatus status, Long doctorId, Long specialtyId,
                                                    LocalDate from, LocalDate to, Pageable pageable) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new BusinessException("to", "End date must not be before start date");
        }
        Specification<Appointment> spec = Specification.allOf(
                AppointmentSpecifications.hasStatus(status),
                AppointmentSpecifications.hasDoctor(doctorId),
                AppointmentSpecifications.hasSpecialty(specialtyId),
                AppointmentSpecifications.onOrAfter(from),
                AppointmentSpecifications.onOrBefore(to),
                AppointmentSpecifications.matchesSearch(search));
        return PageResponse.from(appointmentRepository.findAll(spec, pageable), mapper::toResponse);
    }

    @Transactional(readOnly = true)
    public AppointmentResponse get(Long id) {
        return mapper.toResponse(load(id));
    }

    @Transactional
    public AppointmentResponse updateStatus(Long id, AppointmentStatus target) {
        Appointment appointment = load(id);
        AppointmentStatus current = appointment.getStatus();
        if (current == target) {
            return mapper.toResponse(appointment);
        }
        if (!current.canTransitionTo(target)) {
            throw new InvalidStatusTransitionException(current, target);
        }
        appointment.changeStatus(target);
        if (current == AppointmentStatus.PAYMENT_PENDING) {
            appointment.setPaymentExpiresAt(null);
        }
        Appointment saved = appointmentRepository.saveAndFlush(appointment);
        audit.record("STATUS", "Appointment", id, current + " -> " + target
                + (target == AppointmentStatus.CANCELLED && saved.isPaidOnline() ? " (paid online: refund from Razorpay if due)" : ""));
        // An unpaid hold was never confirmed to the patient, so cancelling it sends nothing.
        if (target == AppointmentStatus.CANCELLED && current == AppointmentStatus.CONFIRMED) {
            events.publishEvent(new AppointmentMessageEvent(id, TemplatePurpose.APPOINTMENT_CANCELLED));
        }
        if (target == AppointmentStatus.COMPLETED) {
            events.publishEvent(new AppointmentMessageEvent(id, TemplatePurpose.APPOINTMENT_COMPLETED));
        }
        return mapper.toResponse(saved);
    }

    /** Moves an appointment within the same doctor's calendar. The previous time is released in the same transaction. */
    @Transactional
    public AppointmentResponse reschedule(Long id, RescheduleRequest request) {
        Appointment appointment = load(id);
        if (!appointment.getStatus().isReschedulable()) {
            throw new BusinessException("status",
                    "Only confirmed appointments can be rescheduled (current: " + appointment.getStatus() + ")");
        }
        if (appointment.getAppointmentDate().equals(request.appointmentDate())
                && appointment.getAppointmentTime().equals(request.appointmentTime())) {
            throw new BusinessException("appointmentTime", "The new slot is the same as the current one");
        }
        Doctor doctor = doctorRepository.findByIdForUpdate(appointment.getDoctor().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Doctor", appointment.getDoctor().getId()));
        LocalTime end = scheduleEngine.requireBookable(doctor, request.appointmentDate(), request.appointmentTime(),
                appointment.getService().getEstimatedDuration(), appointment.getId());
        requireNoPatientOverlap(appointment.getPatient().getPhone(), request.appointmentDate(),
                request.appointmentTime(), end, appointment.getId());
        String previous = appointment.getAppointmentDate() + " " + appointment.getAppointmentTime();
        // A discount already given is honoured; moving into a running offer's dates earns it (when offers apply).
        boolean offersAllowed = appointment.getPaymentMethod() == PaymentMethod.ONLINE
                || !paymentSettings.onlinePaymentReady() || !hasFee(appointment.getConsultationFee());
        if (appointment.getTreatmentDiscountPercent() == null && offersAllowed) {
            appointment.setTreatmentDiscountPercent(appointment.getService().offerPercentFor(request.appointmentDate()));
        }
        appointment.setAppointmentDate(request.appointmentDate());
        appointment.setAppointmentTime(request.appointmentTime());
        appointment.setEndTime(end);
        Appointment saved = saveGuardingSlot(appointment);
        audit.record("RESCHEDULE", "Appointment", id, previous + " -> " + saved.getAppointmentDate() + " " + saved.getAppointmentTime());
        events.publishEvent(new AppointmentMessageEvent(id, TemplatePurpose.APPOINTMENT_RESCHEDULED));
        return mapper.toResponse(saved);
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter CLOCK_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    /**
     * One person can't be in two appointments at once: rejects a booking/reschedule that overlaps another active
     * appointment of the same patient (same phone) on that date, with any doctor. Matters now that slots can be
     * shared, where nothing else stops the same patient booking the same time twice.
     */
    private void requireNoPatientOverlap(String phone, LocalDate date, LocalTime start, LocalTime end, Long excludeId) {
        List<Appointment> overlaps = appointmentRepository.findPatientOverlaps(phone, date, start, end,
                excludeId == null ? -1L : excludeId);
        if (overlaps.isEmpty()) {
            return;
        }
        Appointment existing = overlaps.getFirst();
        String when = DAY.format(existing.getAppointmentDate()) + " at " + CLOCK_TIME.format(existing.getAppointmentTime());
        String message = existing.getStatus() == AppointmentStatus.PAYMENT_PENDING
                ? "You already have an appointment with " + existing.getDoctor().getFullName() + " on " + when
                  + " that is awaiting payment. Complete or cancel it from your profile, or choose a different time."
                : "You already have an appointment with " + existing.getDoctor().getFullName() + " on " + when
                  + ". Please choose a different time.";
        throw new BusinessException("appointmentTime", message);
    }

    private Appointment load(Long id) {
        return appointmentRepository.findWithDetailsById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment", id));
    }

    /** Returning patients are identified by normalised phone number; their name/email are refreshed. */
    private Patient upsertPatient(String fullName, String rawPhone, String rawEmail) {
        String phone = ValidationPatterns.normalizePhone(rawPhone);
        Patient patient = patientRepository.findByPhone(phone).orElseGet(Patient::new);
        patient.setPhone(phone);
        patient.setFullName(fullName.trim());
        String email = ValidationPatterns.trimToNull(rawEmail);
        if (email != null) {
            patient.setEmail(email.toLowerCase());
        }
        return patientRepository.save(patient);
    }

    private Appointment saveGuardingSlot(Appointment appointment) {
        try {
            return appointmentRepository.saveAndFlush(appointment);
        } catch (DataIntegrityViolationException ex) {
            // A database constraint (unique start / PostgreSQL overlap exclusion) rejected the write.
            throw new SlotUnavailableException();
        }
    }
}
