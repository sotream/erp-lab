package lab.erp.billing.contracts;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The part of a Fleet swap that billing keeps; only built from a body that passed the check. */
record FleetSwap(UUID id, UUID contractId, LocalDate swapDate, int startKm, int odometerKm, int priorKm,
        List<FleetReturn.Damage> damages) {}
