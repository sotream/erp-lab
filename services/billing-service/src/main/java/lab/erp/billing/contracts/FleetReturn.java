package lab.erp.billing.contracts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The part of a Fleet return that billing keeps; only built from a body that passed the check. */
record FleetReturn(UUID id, UUID contractId, UUID vehicleId, LocalDate returnDate, int startKm, int odometerKm,
        int priorKm, List<Damage> damages) {

    record Damage(String description, BigDecimal amount) {}
}
