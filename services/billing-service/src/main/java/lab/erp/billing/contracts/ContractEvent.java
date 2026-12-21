package lab.erp.billing.contracts;

import java.util.UUID;

/** {@code returnId} is set for {@code ContractReturned} only, {@code swapId} for {@code ContractVehicleSwapped} only. */
record ContractEvent(UUID eventId, String type, UUID contractId, UUID returnId, UUID swapId) {}
