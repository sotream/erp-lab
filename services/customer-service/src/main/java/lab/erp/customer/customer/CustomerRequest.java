package lab.erp.customer.customer;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** Registration body; which fields are required or forbidden depends on the kind, so the controller checks that. */
public record CustomerRequest(
        @NotNull CustomerKind kind,
        @Size(min = 1, max = 100, message = "must be 1 to 100 characters") String firstName,
        @Size(min = 1, max = 100, message = "must be 1 to 100 characters") String lastName,
        LocalDate dateOfBirth,
        @Size(min = 1, max = 100, message = "must be 1 to 100 characters") String companyName,
        @Size(min = 1, max = 50, message = "must be 1 to 50 characters") String registrationNumber,
        @NotBlank @Email @Size(max = 254) String email) {

    public CustomerRequest {
        firstName = trim(firstName);
        lastName = trim(lastName);
        companyName = trim(companyName);
        registrationNumber = trim(registrationNumber);
        email = trim(email);
    }

    private static String trim(String s) {
        return s == null ? null : s.strip();
    }
}
