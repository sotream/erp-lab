package lab.erp.fleet.messaging;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lab.erp.messaging.OutboxWriter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes a reply to the outbox; joins the caller's transaction so state and message commit together. */
@Component
public class Outbox {

    private final OutboxWriter writer;

    Outbox(OutboxWriter writer) {
        this.writer = writer;
    }

    /**
     * @param type {@code VehicleReserved}, {@code VehicleReservationRejected}, {@code VehicleReturned}, {@code VehicleSold} or {@code VehicleSaleRejected}; the key is the contract id (design D4)
     * @param reason {@code NOT_IN_STOCK}, {@code NOT_FOUND}, {@code NOT_HELD} or {@code RETURNED} for a rejection, otherwise null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void reply(String type, UUID contractId, UUID vehicleId, String reason) {
        reply(type, contractId, vehicleId, reason, null);
    }

    /** @param returnId set for {@code VehicleReturned}, otherwise null */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reply(String type, UUID contractId, UUID vehicleId, String reason, UUID returnId) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("contractId", contractId.toString());
        fields.put("vehicleId", vehicleId.toString());
        if (reason != null) {
            fields.put("reason", reason);
        }
        if (returnId != null) {
            fields.put("returnId", returnId.toString());
        }
        writer.append(MessagingConfig.EVENTS, contractId.toString(), type, fields);
    }

    /** {@code VehicleSwapped}: vehicle facts only, no amounts, damage text or names (design D6). Keyed by the contract. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void swapped(UUID contractId, UUID oldVehicleId, UUID swapId, UUID newVehicleId, String newVin,
                        String newMake, String newModel, LocalDate swapDate, int odometerKm, int newStartKm) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("contractId", contractId.toString());
        fields.put("vehicleId", oldVehicleId.toString());
        fields.put("newVehicleId", newVehicleId.toString());
        fields.put("swapId", swapId.toString());
        fields.put("newVin", newVin);
        fields.put("newMake", newMake);
        fields.put("newModel", newModel);
        fields.put("swapDate", swapDate.toString());
        fields.put("odometerKm", odometerKm);
        fields.put("newStartKm", newStartKm);
        writer.append(MessagingConfig.EVENTS, contractId.toString(), "VehicleSwapped", fields);
    }
}
