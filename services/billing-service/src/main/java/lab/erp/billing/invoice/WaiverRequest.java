package lab.erp.billing.invoice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record WaiverRequest(@NotNull Long version, @NotBlank @Size(max = 500) @Pattern.List({@Pattern(regexp = "[^\\u0000]*", message = "must not contain NUL"),
            @Pattern(regexp = "(?s).*[^\\s\\p{Z}\\u200B\\uFEFF].*", message = "must not be blank")}) String reason) {
    WaiverRequest {
        reason = reason == null ? null : reason.strip();
    }
}
