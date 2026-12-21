package lab.erp.contract.contract;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.TenantId;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One entry of a contract's swap history (design D7). */
@Entity
@Table(name = "contract_vehicle_swap")
class ContractVehicleSwap {

    @Id
    UUID swapId;

    /** Filled and filtered by Hibernate from the tenant context; row-level security is the backstop (ADR 0024). */
    @TenantId
    String tenantId;

    UUID contractId;
    UUID oldVehicleId;
    String oldVin;
    UUID newVehicleId;
    String newVin;
    LocalDate swapDate;
    int odometerKm;
    int newStartKm;
    Instant swappedAt;

    protected ContractVehicleSwap() {}

    ContractVehicleSwap(UUID swapId, UUID contractId, UUID oldVehicleId, String oldVin, ReplyEvent.Swap s,
                        Instant swappedAt) {
        this.swapId = swapId;
        this.contractId = contractId;
        this.oldVehicleId = oldVehicleId;
        this.oldVin = oldVin;
        this.newVehicleId = s.newVehicleId();
        this.newVin = s.newVin();
        this.swapDate = s.swapDate();
        this.odometerKm = s.odometerKm();
        this.newStartKm = s.newStartKm();
        this.swappedAt = swappedAt;
    }
}
