package lab.erp.customer.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** {@code decision} is a string so an unknown value is a 422 naming the field. */
public record DecisionRequest(
        @NotNull @Pattern(regexp = "APPROVED|REJECTED", message = "must be APPROVED or REJECTED") String decision,
        @NotBlank @Size(max = 500, message = "must be 1 to 500 characters") String reason,
        @NotNull Long version) {

    public DecisionRequest {
        reason = reason == null ? null : reason.strip();
    }
}
