package lab.erp.contract.contract;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import org.hibernate.annotations.TenantId;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "contract")
class Contract {

    @Id
    UUID id;

    /** Filled and filtered by Hibernate from the tenant context; row-level security is the backstop (ADR 0024). */
    @TenantId
    String tenantId;

    UUID applicationId;
    UUID customerId;
    String customerName;
    UUID vehicleId;
    String vin;
    String make;
    String model;
    BigDecimal listPrice;
    int termMonths;
    BigDecimal downPayment;
    int residualPercent;
    BigDecimal residualValue;
    int kmPerYear;
    BigDecimal annualRate;
    BigDecimal monthlyPayment;
    BigDecimal totalPayments;
    BigDecimal totalInterest;
    LocalDate startDate;

    @Enumerated(EnumType.STRING)
    ContractStatus status;

    String cancelReason;
    String cancelledBy;
    Instant cancelledAt;
    String signedBy;
    Instant signedAt;
    UUID returnId;
    Instant returnedAt;
    Instant closedAt;
    UUID finalInvoiceId;
    LocalDate buyoutDate;
    String buyoutRequestedBy;
    Instant buyoutRequestedAt;
    String createdBy;
    Instant createdAt;

    // null until first insert, so Spring Data sees an assigned-id entity as new
    @Version
    Long version;

    @ElementCollection
    @CollectionTable(name = "contract_schedule_row", joinColumns = @JoinColumn(name = "contract_id"))
    @OrderBy("number")
    List<ScheduleRow> schedule;

    /** Read-only view of the swap history, oldest first; rows are written through {@link ContractSwapRepository}. */
    @OneToMany(fetch = FetchType.LAZY)
    @JoinColumn(name = "contractId", insertable = false, updatable = false)
    @OrderBy("swappedAt, swapId")
    List<ContractVehicleSwap> swaps;

    void clearBuyout() {
        buyoutDate = null;
        buyoutRequestedBy = null;
        buyoutRequestedAt = null;
    }

    protected Contract() {}

    Contract(UUID id) {
        this.id = id;
    }
}
