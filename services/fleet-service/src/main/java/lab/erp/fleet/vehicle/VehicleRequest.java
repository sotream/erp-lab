package lab.erp.fleet.vehicle;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Locale;

/** Registration body. The upper year bound depends on the clock, so the controller checks it. */
public record VehicleRequest(
        @NotNull @Pattern(regexp = "[A-HJ-NPR-Z0-9]{17}", message = "must be 17 characters of A-H J-N P R-Z 0-9")
        String vin,
        @NotBlank @Size(max = 60) String make,
        @NotBlank @Size(max = 60) String model,
        @NotNull @Min(1990) Integer year,
        @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("10000000.00") @Digits(integer = 8, fraction = 2)
        BigDecimal listPrice,
        @NotNull @Min(0) @Max(2_000_000) Integer mileageKm) {

    public VehicleRequest {
        if (vin != null) vin = vin.strip().toUpperCase(Locale.ROOT);
    }
}
