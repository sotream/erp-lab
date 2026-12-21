package lab.erp.fleet.vehicle;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record MileageRequest(@NotNull @Min(0) @Max(2_000_000) Integer mileageKm, @NotNull Long version) {}
