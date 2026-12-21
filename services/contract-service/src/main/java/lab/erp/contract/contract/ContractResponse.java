package lab.erp.contract.contract;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ContractResponse(
        UUID id,
        UUID applicationId,
        UUID customerId,
        String customerName,
        Vehicle vehicle,
        int termMonths,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal downPayment,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Integer residualPercent,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal residualValue,
        int kmPerYear,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal annualRate,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyPayment,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalPayments,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalInterest,
        LocalDate startDate,
        ContractStatus status,
        Cancellation cancellation,
        String signedBy,
        Instant signedAt,
        UUID returnId,
        Instant returnedAt,
        Instant closedAt,
        UUID finalInvoiceId,
        LocalDate buyoutFrom,
        Buyout buyout,
        String createdBy,
        Long version,
        List<Row> schedule,
        List<Swap> swaps) {

    record Vehicle(UUID id, String vin, String make, String model,
                   @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal listPrice) {}

    record VehicleRef(UUID id, String vin) {}

    record Swap(UUID swapId, LocalDate swapDate, VehicleRef oldVehicle, VehicleRef newVehicle, int odometerKm,
                int newStartKm) {}

    record Buyout(LocalDate date, String requestedBy, Instant requestedAt) {}

    record Cancellation(String reason, String cancelledBy, Instant cancelledAt) {}

    record Row(int number, LocalDate dueDate,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal payment,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal interest,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal principal,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balance) {}

    static ContractResponse of(Contract c, boolean withSchedule) {
        return new ContractResponse(c.id, c.applicationId, c.customerId, c.customerName,
                new Vehicle(c.vehicleId, c.vin, c.make, c.model, c.listPrice), c.termMonths, c.downPayment,
                c.residualPercent, c.residualValue, c.kmPerYear, c.annualRate, c.monthlyPayment, c.totalPayments,
                c.totalInterest, c.startDate, c.status,
                c.status == ContractStatus.CANCELLED ? new Cancellation(c.cancelReason, c.cancelledBy, c.cancelledAt) : null,
                c.signedBy, c.signedAt, c.returnId, c.returnedAt, c.closedAt, c.finalInvoiceId,
                withSchedule ? c.startDate.plusMonths(c.termMonths - 1) : null,
                c.buyoutDate == null ? null : new Buyout(c.buyoutDate, c.buyoutRequestedBy, c.buyoutRequestedAt),
                c.createdBy, c.version,
                withSchedule ? c.schedule.stream().map(r -> new Row(r.number(), r.dueDate(), r.payment(),
                        r.interest(), r.principal(), r.balance())).toList() : null,
                withSchedule ? swapsOf(c) : null);
    }

    private static List<Swap> swapsOf(Contract c) {
        if (c.swaps == null) return List.of(); // a contract built in this transaction
        return c.swaps.stream().map(w -> new Swap(w.swapId, w.swapDate, new VehicleRef(w.oldVehicleId, w.oldVin),
                new VehicleRef(w.newVehicleId, w.newVin), w.odometerKm, w.newStartKm)).toList();
    }
}
