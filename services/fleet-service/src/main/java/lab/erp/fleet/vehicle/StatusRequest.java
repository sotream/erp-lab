package lab.erp.fleet.vehicle;

import jakarta.validation.constraints.NotNull;

public record StatusRequest(@NotNull VehicleStatus status, @NotNull Long version) {}
