package lab.erp.contract.contract;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A validated reply from Fleet or Billing. {@code reason} is set only on {@code VehicleReservationRejected},
 * {@code returnId} on {@code VehicleReturned}, {@code swap} on {@code VehicleSwapped}; {@code FinalInvoiceIssued}
 * has {@code invoiceId} and no vehicle.
 */
record ReplyEvent(UUID eventId, String type, UUID contractId, UUID vehicleId, String reason, UUID returnId,
                    UUID invoiceId, Swap swap) {

    /** The validated facts of a {@code VehicleSwapped}; {@code vehicleId} of the event is the old car. */
    record Swap(UUID swapId, UUID newVehicleId, String newVin, String newMake, String newModel, LocalDate swapDate,
                int odometerKm, int newStartKm) {}
}
