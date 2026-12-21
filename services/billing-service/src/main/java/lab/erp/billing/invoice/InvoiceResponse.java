package lab.erp.billing.invoice;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Detail has payments, fees and the final part; list items leave them out (null, not serialized). */
@JsonInclude(JsonInclude.Include.NON_NULL)
record InvoiceResponse(
        UUID id, UUID contractId, UUID customerId, String customerName, String kind, Integer installment,
        Integer installments,
        LocalDate issueDate, LocalDate dueDate,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lateFees,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal paid,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal outstanding,
        String status, LocalDate issuedOn, long version, List<Payment> payments, List<Fee> fees,
        @JsonProperty("final") FinalPart finalPart, Waiver waiver,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal credited,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal creditable, List<CreditNote> creditNotes,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal creditBalance,
        SwapPart swap, BuyoutPart buyout) {

    /** The parts of a BUYOUT invoice; the voided-installments pair and the rent triple are absent when they do not apply. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BuyoutPart(LocalDate buyoutDate, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal residualValue,
                      Integer installmentsVoided, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal remainingPrincipal,
                      LocalDate contractEnd, Integer daysLate,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyPayment,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lateUseCharge) {}

    /** The reason is null (absent) for readers other than accountant and admin. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CreditNote(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String reason, String issuedBy,
                      Instant issuedAt) {}

    /** The reason is null (absent) for readers other than accountant and admin. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Waiver(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String reason, String waivedBy,
                  Instant waivedAt) {}

    /** The excess-mileage part and the damage lines of a FINAL invoice (null for installments). */
    record FinalPart(UUID returnId, LocalDate returnDate, int monthsOfUse, int kmPerYear, int kmAllowance, int kmDriven,
                     int kmExcess, @JsonInclude(JsonInclude.Include.NON_NULL) Integer kmExcessBilled,
                     @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal ratePerKm,
                     @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal excessCharge, List<Damage> damages,
                     @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal damagesTotal,
                     @JsonInclude(JsonInclude.Include.NON_NULL) LateReturn lateReturn,
                     @JsonInclude(JsonInclude.Include.NON_NULL) EarlyTermination earlyTermination) {}

    /** The excess-mileage part and the damage lines of a SWAP invoice (null for other kinds); kmExcessBilled is 0 when none. */
    record SwapPart(UUID swapId, LocalDate swapDate, int monthsOfUse, int kmPerYear, int kmAllowance, int kmDriven,
                    int kmExcessBilled, int kmExcess, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal ratePerKm,
                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal excessCharge, List<Damage> damages,
                    @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal damagesTotal) {}

    /** Payoff of the installments the final invoice voided; null (absent) when it voided none. */
    record EarlyTermination(int installmentsVoided,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal remainingPrincipal,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal penaltyRate,
                            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal penalty) {}

    /** Rent for a return after the contract end; null (absent) when the return was not late. */
    record LateReturn(LocalDate contractEnd, int daysLate,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyPayment,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal charge) {}

    record Damage(String description, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {}


    record Payment(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, LocalDate paidOn,
                   String recordedBy, Instant recordedAt, String source) {}

    record Fee(LocalDate feeDate, String kind, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {}
}
