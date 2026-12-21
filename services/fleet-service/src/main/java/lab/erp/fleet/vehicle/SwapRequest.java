package lab.erp.fleet.vehicle;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record SwapRequest(
        @NotNull Long version,
        @NotNull UUID replacementVehicleId,
        @NotNull @Min(0) @Max(2_000_000) Integer odometerKm,
        @NotNull @Size(max = 10) List<@NotNull @Valid DamageLine> damages) {}
