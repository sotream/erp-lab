package lab.erp.fleet.vehicle;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record VehicleResponse(
        UUID id,
        String vin,
        String make,
        String model,
        int year,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal listPrice,
        int mileageKm,
        VehicleStatus status,
        long version,
        UUID contractId,
        LocalDate leaseStartDate,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal leaseListPrice,
        UUID returnId,
        LocalDate soldOn) {

    static VehicleResponse of(Vehicle v) {
        return new VehicleResponse(v.id, v.vin, v.make, v.model, v.year, v.listPrice.setScale(2), v.mileageKm,
                v.status, v.version, v.contractId, v.leaseStartDate,
                v.leaseListPrice == null ? null : v.leaseListPrice.setScale(2), v.returnId, v.soldOn);
    }
}
