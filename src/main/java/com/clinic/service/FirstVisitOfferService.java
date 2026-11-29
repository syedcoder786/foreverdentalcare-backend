package com.clinic.service;

import com.clinic.entity.Appointment;
import com.clinic.entity.ClinicSettings;
import com.clinic.enums.AppointmentStatus;
import com.clinic.repository.AppointmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.Set;

/**
 * Online first-visit discount (percent off the doctor's consultation fee, set in Admin -> Clinic settings).
 * <p>
 * Rules:
 * <ul>
 *   <li>Only website bookings that qualify for offers (paid online, see AppointmentService) and have a consultation
 *       fee can carry it: there is nothing to take a percentage of otherwise.</li>
 *   <li>A patient gets it while they have never had a confirmed or completed appointment, and at most one active
 *       (awaiting payment / confirmed / completed) appointment carries it.</li>
 *   <li>If that appointment is cancelled (or its payment hold expires), the next booking can get it again. The
 *       cancelled appointment keeps its percent for history.</li>
 * </ul>
 * Called inside the caller's transaction.
 */
@Service
@RequiredArgsConstructor
public class FirstVisitOfferService {

    private static final Set<AppointmentStatus> VISITED = EnumSet.of(AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);
    private static final Set<AppointmentStatus> ACTIVE =
            EnumSet.of(AppointmentStatus.PAYMENT_PENDING, AppointmentStatus.CONFIRMED, AppointmentStatus.COMPLETED);

    private final AppointmentRepository repository;
    private final ClinicSettingsService settingsService;

    /** For a new appointment, before it is saved (patient must already be persisted). */
    public void applyOnBooking(Appointment appointment) {
        ClinicSettings s = settingsService.getSettings();
        if (!appointment.isOnlineBooking() || !hasFee(appointment)
                || !s.isFirstVisitOfferEnabled() || s.getFirstVisitDiscountPercent() == null) {
            return;
        }
        Long patientId = appointment.getPatient().getId();
        long self = appointment.getId() == null ? -1L : appointment.getId();
        if (repository.existsByPatientIdAndStatusInAndIdNot(patientId, VISITED, self)) {
            return;
        }
        if (repository.findFirstByPatientIdAndStatusInAndFirstVisitDiscountPercentIsNotNullAndIdNot(patientId, ACTIVE, self).isPresent()) {
            return;
        }
        appointment.setFirstVisitDiscountPercent(s.getFirstVisitDiscountPercent());
    }

    private static boolean hasFee(Appointment a) {
        return a.getConsultationFee() != null && a.getConsultationFee().signum() > 0;
    }
}
