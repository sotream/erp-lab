package lab.erp.fleet.vehicle;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReturnResponse(
        UUID id,
        UUID vehicleId,
        UUID contractId,
        LocalDate returnDate,
        int startKm,
        int odometerKm,
        int kmDriven,
        int priorKm,
        List<DamageLine> damages,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal damagesTotal,
        String status,
        String recordedBy,
        Instant recordedAt,
        Instant completedAt) {}
