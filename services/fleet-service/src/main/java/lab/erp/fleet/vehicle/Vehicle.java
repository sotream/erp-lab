package lab.erp.fleet.vehicle;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Formula;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;

@Entity
public class Vehicle {

    @Id
    UUID id;

    /** Filled and filtered by Hibernate from the tenant context; row-level security is the backstop (ADR 0024). */
    @TenantId
    String tenantId;

    @JdbcTypeCode(SqlTypes.CHAR)
    String vin;

    String make;
    String model;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    int year;

    BigDecimal listPrice;
    int mileageKm;

    @Enumerated(EnumType.STRING)
    VehicleStatus status;

    /** Holder of a LEASED vehicle, null otherwise. */
    UUID contractId;

    /** Lease start from the ReserveVehicle command; null when unknown or not leased. */
    LocalDate leaseStartDate;

    /** Mileage at handover (taken at reserve); not null exactly while LEASED. */
    Integer leaseStartKm;

    /** Km driven in earlier cars of this lease; not null exactly while LEASED. */
    Integer leasePriorKm;

    /** The list price the lease was calculated on; set exactly while LEASED (V7). */
    BigDecimal leaseListPrice;

    /** The contract that bought the car out; set with {@code soldOn} on SOLD only (V8). */
    UUID soldContractId;

    LocalDate soldOn;

    /** The open return, null when none. Read-only. */
    @Formula("(select r.id from vehicle_return r where r.vehicle_id = id and r.status = 'RECORDED')")
    UUID returnId;

    // null until first insert, so Spring Data sees an assigned-id entity as new
    @Version
    Long version;

    Instant createdAt;

    protected Vehicle() {}

    Vehicle(UUID id, VehicleRequest r, Instant createdAt) {
        this.id = id;
        this.vin = r.vin();
        this.make = r.make();
        this.model = r.model();
        this.year = r.year();
        this.listPrice = r.listPrice().setScale(2);
        this.mileageKm = r.mileageKm();
        this.status = VehicleStatus.IN_STOCK;
        this.createdAt = createdAt;
    }
}
