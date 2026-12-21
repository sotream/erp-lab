package lab.erp.customer.application;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/** Ids are strings so a malformed one is a 422 naming the field, not a 400. */
public record ApplicationRequest(
        @NotNull @Pattern(regexp = UUID_RE, message = "must be a UUID") String customerId,
        @NotNull @Pattern(regexp = UUID_RE, message = "must be a UUID") String vehicleId,
        @NotNull @Min(value = 12, message = "must be 12 to 60") @Max(value = 60, message = "must be 12 to 60")
        Integer termMonths,
        @NotNull @DecimalMin(value = "0", message = "must be 0 or more")
        @Digits(integer = 10, fraction = 2, message = "must have at most 2 decimals") BigDecimal downPayment,
        @NotNull @DecimalMin(value = "0", inclusive = false, message = "must be above 0")
        @Digits(integer = 10, fraction = 2, message = "must have at most 2 decimals") BigDecimal monthlyIncome,
        @NotNull @DecimalMin(value = "0", message = "must be 0 or more")
        @Digits(integer = 10, fraction = 2, message = "must have at most 2 decimals") BigDecimal monthlyObligations) {

    static final String UUID_RE = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";
}
