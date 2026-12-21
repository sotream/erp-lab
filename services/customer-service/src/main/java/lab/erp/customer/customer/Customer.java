package lab.erp.customer.customer;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import org.hibernate.annotations.TenantId;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;

@Entity
public class Customer {

    @Id
    UUID id;

    /** Filled and filtered by Hibernate from the tenant context; row-level security is the backstop (ADR 0024). */
    @TenantId
    String tenantId;

    @Enumerated(EnumType.STRING)
    CustomerKind kind;

    String firstName;
    String lastName;
    LocalDate dateOfBirth;
    String companyName;
    String registrationNumber;
    String registrationKey;
    String email;
    String emailKey;
    String sortName;
    Instant registeredAt;

    // null until first insert, so Spring Data sees an assigned-id entity as new
    @Version
    Long version;

    protected Customer() {}

    public CustomerKind kind() { return kind; }

    Customer(UUID id, CustomerRequest r, Instant registeredAt) {
        this.id = id;
        this.kind = r.kind();
        this.firstName = r.firstName();
        this.lastName = r.lastName();
        this.dateOfBirth = r.dateOfBirth();
        this.companyName = r.companyName();
        this.registrationNumber = r.registrationNumber();
        this.email = r.email();
        this.emailKey = r.email().toLowerCase(Locale.ROOT);
        if (kind == CustomerKind.COMPANY) {
            this.registrationKey = r.registrationNumber().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
            this.sortName = r.companyName().toLowerCase(Locale.ROOT);
        } else {
            this.sortName = (r.lastName() + " " + r.firstName()).toLowerCase(Locale.ROOT);
        }
        this.registeredAt = registeredAt;
    }
}
