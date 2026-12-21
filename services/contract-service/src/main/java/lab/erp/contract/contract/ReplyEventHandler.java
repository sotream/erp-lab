package lab.erp.contract.contract;

import lab.erp.messaging.ProcessedEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Idempotent consumer: the dedupe row and the business change commit together (ADR 0008). */
@Component
class ReplyEventHandler {

    private final ProcessedEvents processed;
    private final ContractReplies replies;

    ReplyEventHandler(ProcessedEvents processed, ContractReplies replies) {
        this.replies = replies;
        this.processed = processed;
    }

    /** @return false only for a {@code VehicleSwapped} that fits no contract (a stuck swap); the caller logs it */
    @Transactional
    boolean handle(ReplyEvent event) {
        if (!processed.markProcessed(event.eventId())) {
            return true; // duplicate
        }
        switch (event.type()) {
            case "VehicleReserved" -> replies.reserved(event.contractId(), event.vehicleId());
            case "VehicleReturned" -> replies.returned(event.contractId(), event.vehicleId(), event.returnId());
            case "FinalInvoiceIssued" -> replies.finalInvoiced(event.contractId(), event.invoiceId());
            case "VehicleSold" -> replies.sold(event.contractId(), event.vehicleId());
            case "VehicleSaleRejected" -> replies.saleRejected(event.contractId(), event.vehicleId(), event.reason());
            case "VehicleReservationRejected" -> replies.rejected(event.contractId(), event.vehicleId());
            case "VehicleSwapped" -> {
                return replies.swapped(event.contractId(), event.vehicleId(), event.swap());
            }
            default -> throw new IllegalStateException("Unexpected reply type");
        }
        return true;
    }
}
