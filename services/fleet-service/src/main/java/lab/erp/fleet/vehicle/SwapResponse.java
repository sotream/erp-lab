package lab.erp.fleet.vehicle;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record SwapResponse(
        UUID id,
        UUID contractId,
        UUID oldVehicleId,
        UUID newVehicleId,
        LocalDate swapDate,
        int startKm,
        int odometerKm,
        int kmDriven,
        int priorKm,
        int newStartKm,
        List<DamageLine> damages,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal damagesTotal,
        String oldVehicleStatus,
        String recordedBy,
        Instant recordedAt) {}
