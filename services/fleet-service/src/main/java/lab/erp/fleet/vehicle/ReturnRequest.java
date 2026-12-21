package lab.erp.fleet.vehicle;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ReturnRequest(
        @NotNull Long version,
        @NotNull @Min(0) @Max(2_000_000) Integer odometerKm,
        @NotNull @Size(max = 10) List<@NotNull @Valid DamageLine> damages) {}
