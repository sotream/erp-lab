package lab.erp.fleet.vehicle;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** One damage line of a return, in the request and in the response. Messages never echo the sent value. */
public record DamageLine(
        @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\u0000]*", message = "must not contain NUL characters")
        String description,
        @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("20000.00") @Digits(integer = 5, fraction = 2)
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        BigDecimal amount) {

    public DamageLine {
        description = description == null ? null : description.strip();
    }
}
