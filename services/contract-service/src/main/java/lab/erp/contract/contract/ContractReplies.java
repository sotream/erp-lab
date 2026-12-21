package lab.erp.contract.contract;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lab.erp.contract.messaging.Outbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Applies Fleet's replies to the contract (design D3); joins the consumer's transaction. A conflict retries. */
@Component
class ContractReplies {

    private static final Logger log = LoggerFactory.getLogger(ContractReplies.class);

    static final String GONE = "The vehicle is no longer available";

    private final ContractRepository repo;
    private final Outbox outbox;
    private final ContractSwapRepository swaps;
    private final Clock clock;

    ContractReplies(ContractRepository repo, ContractSwapRepository swaps, Outbox outbox, Clock clock) {
        this.swaps = swaps;
        this.repo = repo;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    void reserved(UUID contractId, UUID vehicleId) {
        repo.findById(contractId).filter(c -> c.vehicleId.equals(vehicleId)).ifPresent(c -> {
            if (c.status == ContractStatus.SIGNING) {
                c.status = ContractStatus.SIGNED;
                repo.saveAndFlush(c);
                outbox.event("ContractSigned", c.id);
            } else if (c.status == ContractStatus.CANCELLED) {
                outbox.command("ReleaseVehicle", c.id, c.vehicleId); // compensation: the car is held for nobody
            }
        });
    }

    @Transactional
    void returned(UUID contractId, UUID vehicleId, UUID returnId) {
        repo.findById(contractId).filter(c -> c.vehicleId.equals(vehicleId)).ifPresent(c -> {
            if (c.status == ContractStatus.SIGNED || c.status == ContractStatus.BUYING_OUT) {
                c.status = ContractStatus.RETURNING;
                c.clearBuyout();
                c.returnId = returnId;
                c.returnedAt = clock.instant();
                repo.saveAndFlush(c);
                outbox.event("ContractReturned", c.id, returnId);
            }
        });
    }

    /**
     * Design D2, D7. A known swap id changes nothing. A CANCELLED contract releases the replacement; a SIGNED one that
     * holds the old car takes the new one, with history and event. Anything else is a stuck swap: returns false.
     */
    @Transactional
    boolean swapped(UUID contractId, UUID oldVehicleId, ReplyEvent.Swap s) {
        Contract c = repo.findById(contractId).orElse(null);
        if (c == null) return false;
        if (swaps.existsById(s.swapId())) return true;
        if (c.status == ContractStatus.CANCELLED) {
            // ponytail: a repeat (same swapId, new eventId) writes a second release; Fleet releases only the holder,
            // so it is a no-op. No history row is kept for a cancelled contract to dedupe on.
            outbox.command("ReleaseVehicle", c.id, s.newVehicleId());
            return true;
        }
        boolean buyingOut = c.status == ContractStatus.BUYING_OUT;
        if ((c.status != ContractStatus.SIGNED && !buyingOut) || !c.vehicleId.equals(oldVehicleId)) return false;
        // swapped_at must order the history even when the clock does not move
        Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant last = swaps.findFirstByContractIdOrderBySwappedAtDesc(c.id).map(w -> w.swappedAt).orElse(null);
        if (last != null && !at.isAfter(last)) at = last.plus(1, ChronoUnit.MICROS);
        swaps.save(new ContractVehicleSwap(s.swapId(), c.id, c.vehicleId, c.vin, s, at));
        c.status = ContractStatus.SIGNED; // a pending buyout of the old car cannot succeed
        c.clearBuyout();
        c.vehicleId = s.newVehicleId();
        c.vin = s.newVin();
        c.make = s.newMake();
        c.model = s.newModel();
        repo.saveAndFlush(c);
        outbox.swapped(c.id, s.swapId());
        return true;
    }

    @Transactional
    void finalInvoiced(UUID contractId, UUID invoiceId) {
        repo.findById(contractId).ifPresent(c -> {
            if (c.status == ContractStatus.RETURNING || c.status == ContractStatus.BUYING_OUT) {
                boolean returned = c.status == ContractStatus.RETURNING;
                c.status = ContractStatus.CLOSED;
                c.closedAt = clock.instant();
                c.finalInvoiceId = invoiceId;
                repo.saveAndFlush(c);
                if (returned) outbox.command("ReleaseVehicle", c.id, c.vehicleId);
            }
        });
    }

    @Transactional
    void sold(UUID contractId, UUID vehicleId) {
        repo.findById(contractId).filter(c -> c.vehicleId.equals(vehicleId)).ifPresent(c -> {
            if (c.status == ContractStatus.BUYING_OUT) outbox.event("ContractBoughtOut", c.id);
        });
    }

    @Transactional
    void saleRejected(UUID contractId, UUID vehicleId, String reason) {
        repo.findById(contractId).filter(c -> c.vehicleId.equals(vehicleId)).ifPresent(c -> {
            if (c.status == ContractStatus.BUYING_OUT) {
                c.status = ContractStatus.SIGNED;
                c.clearBuyout();
                repo.saveAndFlush(c);
                log.info("Buyout of contract {} rejected for vehicle {}: {}", c.id, vehicleId, reason);
            }
        });
    }

    @Transactional
    void rejected(UUID contractId, UUID vehicleId) {
        repo.findById(contractId).filter(c -> c.vehicleId.equals(vehicleId)).ifPresent(c -> {
            if (c.status == ContractStatus.SIGNING) {
                c.status = ContractStatus.CANCELLED;
                c.cancelReason = GONE;
                c.cancelledBy = "system";
                c.cancelledAt = clock.instant();
                repo.saveAndFlush(c);
            }
        });
    }
}
