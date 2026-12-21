package lab.erp.contract.messaging;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lab.erp.messaging.OutboxWriter;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes a vehicle command to the outbox; joins the caller's transaction so state and message commit together. */
@Component
public class Outbox {

    private final OutboxWriter writer;

    Outbox(OutboxWriter writer) {
        this.writer = writer;
    }

    /** @param type {@code ReserveVehicle} or {@code ReleaseVehicle}; the key is the vehicle id (design D4). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void command(String type, UUID contractId, UUID vehicleId) {
        insert(MessagingConfig.COMMANDS, vehicleId, type, contractId, vehicleId, null, null, null);
    }

    /** {@code ReserveVehicle} carries the lease start date. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(UUID contractId, UUID vehicleId, LocalDate startDate) {
        insert(MessagingConfig.COMMANDS, vehicleId, "ReserveVehicle", contractId, vehicleId, null, startDate, null);
    }

    /** {@code SellVehicle} carries the buyout date. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sell(UUID contractId, UUID vehicleId, LocalDate buyoutDate) {
        insert(MessagingConfig.COMMANDS, vehicleId, "SellVehicle", contractId, vehicleId, null, null, buyoutDate);
    }

    /** @param type {@code ContractSigned} or {@code ContractCancelled}; ids only, the key is the contract id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void event(String type, UUID contractId) {
        insert(MessagingConfig.CONTRACT_EVENTS, contractId, type, contractId, null, null, null, null);
    }

    /** {@code ContractReturned}: the return id only, no amounts. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void event(String type, UUID contractId, UUID returnId) {
        insert(MessagingConfig.CONTRACT_EVENTS, contractId, type, contractId, null, returnId, null, null);
    }

    /** {@code ContractVehicleSwapped}: the swap id only. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void swapped(UUID contractId, UUID swapId) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("contractId", contractId.toString());
        fields.put("swapId", swapId.toString());
        writer.append(MessagingConfig.CONTRACT_EVENTS, contractId.toString(), "ContractVehicleSwapped", fields);
    }

    private void insert(String topic, UUID key, String type, UUID contractId, UUID vehicleId,
                        UUID returnId, LocalDate startDate, LocalDate buyoutDate) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("contractId", contractId.toString());
        if (vehicleId != null) fields.put("vehicleId", vehicleId.toString());
        if (returnId != null) fields.put("returnId", returnId.toString());
        if (startDate != null) fields.put("startDate", startDate.toString());
        if (buyoutDate != null) fields.put("buyoutDate", buyoutDate.toString());
        writer.append(topic, key.toString(), type, fields);
    }
}
