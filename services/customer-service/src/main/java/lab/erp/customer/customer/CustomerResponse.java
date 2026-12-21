package lab.erp.customer.customer;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomerResponse(
        UUID id,
        CustomerKind kind,
        String firstName,
        String lastName,
        LocalDate dateOfBirth,
        String companyName,
        String registrationNumber,
        String email,
        Instant registeredAt) {

    static CustomerResponse of(Customer c) {
        return new CustomerResponse(c.id, c.kind, c.firstName, c.lastName, c.dateOfBirth, c.companyName,
                c.registrationNumber, c.email, c.registeredAt);
    }
}
