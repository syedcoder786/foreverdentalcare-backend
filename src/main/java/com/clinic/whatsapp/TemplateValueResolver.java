package com.clinic.whatsapp;

import com.clinic.entity.Appointment;
import com.clinic.entity.ClinicSettings;
import com.clinic.entity.JsonValues.TemplateParam;
import com.clinic.entity.Patient;
import com.clinic.entity.WhatsAppTemplate;
import com.clinic.enums.PaymentMethod;
import com.clinic.enums.PaymentStatus;
import com.clinic.enums.TemplateParamSource;
import com.clinic.service.ClinicSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Turns a template's placeholder mapping into the actual values for one patient / appointment. */
@Component
@RequiredArgsConstructor
public class TemplateValueResolver {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private final ClinicSettingsService clinicSettingsService;

    /** The data available to a message. Appointment fields are null for marketing messages. */
    public record MessageContext(String patientName, String patientPhone, String serviceName, String doctorName,
                                 LocalDate date, LocalTime time, Long reference,
                                 String paymentMode, String paidOnline, String dueAtClinic) {

        /**
         * Pay at clinic: nothing paid online, the whole fee (after any discounts) is due at the clinic.
         * Online: the amount charged on the website, and whatever of the fee is left for the visit.
         */
        public static MessageContext of(Patient patient, Appointment a) {
            boolean online = a.getPaymentMethod() == PaymentMethod.ONLINE;
            // Money taken online is still shown after a refund (the cancelled message mentions refunds).
            BigDecimal paid = !online || a.getPaymentStatus() == PaymentStatus.UNPAID || a.getAmountPaid() == null
                    ? BigDecimal.ZERO : a.getAmountPaid();
            BigDecimal total = a.finalFee();
            String due = total == null
                    ? "To be decided at your clinic"
                    : rupees(a.isPaidOnline() ? total.subtract(paid).max(BigDecimal.ZERO) : total);
            return new MessageContext(patient.getFullName(), patient.getPhone(), a.getService().getName(),
                    a.getDoctor().getFullName(), a.getAppointmentDate(), a.getAppointmentTime(), a.getId(),
                    online ? "Paid online" : "Pay at clinic", rupees(paid), due);
        }

        public static MessageContext of(Patient patient) {
            return new MessageContext(patient.getFullName(), patient.getPhone(), null, null, null, null, null, null, null, null);
        }

        /** Example data for "Send test". */
        public static MessageContext sample() {
            return new MessageContext("Rahul Sharma", "+919876543210", "Dental check-up", "Dr. S. M. Akif",
                    LocalDate.now().plusDays(1), LocalTime.of(10, 30), 1024L, "Paid online", "₹200", "₹1,300");
        }
    }

    /** "₹1,300" / "₹1,00,000" (Indian digit grouping), with paise only when there are any. */
    static String rupees(BigDecimal amount) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        f.setMinimumFractionDigits(0);
        f.setMaximumFractionDigits(2);
        return "₹" + f.format(amount);
    }

    public WhatsAppClient.TemplateValues resolve(WhatsAppTemplate template, MessageContext ctx) {
        ClinicSettings clinic = clinicSettingsService.getSettings();
        return new WhatsAppClient.TemplateValues(
                values(template.getHeaderParams(), ctx, clinic),
                template.getHeaderMediaUrl(),
                values(template.getBodyParams(), ctx, clinic),
                values(template.getButtonParams(), ctx, clinic));
    }

    private List<String> values(List<TemplateParam> params, MessageContext ctx, ClinicSettings clinic) {
        return params == null ? List.of() : params.stream().map(p -> value(p, ctx, clinic)).toList();
    }

    private static String value(TemplateParam p, MessageContext ctx, ClinicSettings clinic) {
        TemplateParamSource source;
        try {
            source = TemplateParamSource.valueOf(p.source());
        } catch (RuntimeException ex) {
            return "-";
        }
        String value = switch (source) {
            case PATIENT_NAME -> ctx.patientName();
            case PATIENT_FIRST_NAME -> ctx.patientName() == null ? null : ctx.patientName().trim().split("\\s+")[0];
            case SERVICE_NAME -> ctx.serviceName();
            case DOCTOR_NAME -> ctx.doctorName();
            case APPOINTMENT_DATE -> ctx.date() == null ? null : DATE.format(ctx.date());
            case APPOINTMENT_TIME -> ctx.time() == null ? null : TIME.format(ctx.time());
            case BOOKING_REFERENCE -> ctx.reference() == null ? null : String.valueOf(ctx.reference());
            case PAYMENT_MODE -> ctx.paymentMode();
            case AMOUNT_PAID_ONLINE -> ctx.paidOnline();
            case AMOUNT_DUE_AT_CLINIC -> ctx.dueAtClinic();
            case PATIENT_PHONE -> ctx.patientPhone();
            case CLINIC_NAME -> clinic.getClinicName();
            case CLINIC_PHONE -> clinic.getPhone();
            case CLINIC_ADDRESS -> clinic.getAddress();
            case MAP_LINK -> clinic.getMapLinkUrl();
            case CLINIC_HOURS -> clinicHours(clinic);
            case CUSTOM_TEXT -> p.text();
        };
        return value == null || value.isBlank() ? "-" : value.trim();
    }

    private static String clinicHours(ClinicSettings clinic) {
        if (clinic.getOpeningTime() == null || clinic.getClosingTime() == null) return "-";

        String range = TIME.format(clinic.getOpeningTime()) + " – " + TIME.format(clinic.getClosingTime());
        if (clinic.getBreakStartTime() != null && clinic.getBreakEndTime() != null) {
            range += " · Break " + TIME.format(clinic.getBreakStartTime()) + " – " + TIME.format(clinic.getBreakEndTime());
        }

        if (clinic.getWorkingDays() == null || clinic.getWorkingDays().isEmpty()) return range;
        String days = clinic.getWorkingDays().stream()
                .sorted()
                .map(day -> day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH))
                .collect(Collectors.joining(", "));
        return days + ": " + range;
    }
}
