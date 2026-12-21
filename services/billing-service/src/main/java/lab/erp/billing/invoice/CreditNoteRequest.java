package lab.erp.billing.invoice;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

record CreditNoteRequest(
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal amount,
        @NotBlank @Size(max = 500) @Pattern.List({@Pattern(regexp = "[^\\u0000]*", message = "must not contain NUL"),
            @Pattern(regexp = "(?s).*[^\\s\\p{Z}\\u200B\\uFEFF].*", message = "must not be blank")}) String reason,
        @NotNull Long version) {
    CreditNoteRequest {
        reason = reason == null ? null : reason.strip();
    }
}
