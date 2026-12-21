package lab.erp.customer.application;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Amounts are JSON strings with two decimals, like Fleet's listPrice. */
public record ApplicationResponse(
        UUID id,
        UUID customerId,
        Vehicle vehicle,
        int termMonths,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal downPayment,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyIncome,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyObligations,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal paymentEstimate,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal burden,
        int score,
        ApplicationStatus status,
        List<String> reasons,
        long version,
        Instant submittedAt,
        Decision decision) {

    public record Vehicle(UUID id, String vin, String make, String model,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal listPrice) {}

    public record Decision(String reason, String decidedBy, Instant decidedAt) {}

    static ApplicationResponse of(Application a) {
        return new ApplicationResponse(a.id, a.customerId,
                new Vehicle(a.vehicleId, a.vin, a.make, a.model, a.listPrice.setScale(2)),
                a.termMonths, a.downPayment.setScale(2), a.monthlyIncome.setScale(2),
                a.monthlyObligations.setScale(2), a.paymentEstimate.setScale(2), a.burden.setScale(4),
                a.score, a.status, a.reasons, a.version, a.submittedAt,
                a.decidedAt == null ? null : new Decision(a.decisionReason, a.decidedBy, a.decidedAt));
    }
}
