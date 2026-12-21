package lab.erp.customer.application;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import org.hibernate.annotations.TenantId;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "lease_application")
class Application {

    @Id
    UUID id;

    /** Filled and filtered by Hibernate from the tenant context; row-level security is the backstop (ADR 0024). */
    @TenantId
    String tenantId;

    UUID customerId;
    UUID vehicleId;
    String vin;
    String make;
    String model;
    BigDecimal listPrice;
    int termMonths;
    BigDecimal downPayment;
    BigDecimal monthlyIncome;
    BigDecimal monthlyObligations;
    BigDecimal paymentEstimate;
    BigDecimal burden;
    int score;

    @Enumerated(EnumType.STRING)
    ApplicationStatus status;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    List<String> reasons;

    String decidedBy;
    String decisionReason;
    Instant decidedAt;
    Instant submittedAt;

    // null until first insert, so Spring Data sees an assigned-id entity as new
    @Version
    Long version;

    protected Application() {}

    Application(UUID id) {
        this.id = id;
    }
}
