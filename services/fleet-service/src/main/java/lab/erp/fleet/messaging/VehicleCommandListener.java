package lab.erp.fleet.messaging;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lab.erp.messaging.MessageTenant;
import lab.erp.tenancy.TenantContext;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses and validates commands; malformed records are skipped and logged without the payload. */
@Component
class VehicleCommandListener {

    private static final Logger log = LoggerFactory.getLogger(VehicleCommandListener.class);
    private static final Set<String> TYPES = Set.of("ReserveVehicle", "ReleaseVehicle", "SellVehicle");

    private final JsonMapper json;
    private final CommandDispatcher dispatcher;
    VehicleCommandListener(JsonMapper json, CommandDispatcher dispatcher) {
        this.json = json;
        this.dispatcher = dispatcher;
    }

    @KafkaListener(topics = MessagingConfig.COMMANDS) // group id: spring.kafka.consumer.group-id
    void onMessage(ConsumerRecord<String, String> record) {
        VehicleCommand command = parse(record.value());
        String tenant = MessageTenant.of(json, record.value());
        if (command == null || tenant == null) {
            // Neither payload nor type: both come from the sender and may carry anything.
            log.warn("Skipping malformed message {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        TenantContext.runAs(tenant, () -> dispatcher.dispatch(command));
    }

    private VehicleCommand parse(String value) {
        try {
            JsonNode n = json.readTree(value);
            String type = n.path("type").asString(null);
            if (type == null || !TYPES.contains(type)) {
                return null;
            }
            if (type.equals("SellVehicle")) {
                LocalDate date = LocalDate.parse(n.path("buyoutDate").asString(null));
                if (date.getYear() < 1970 || date.getYear() > 2200) return null;
                return new VehicleCommand(uuid(n, "eventId"), type, uuid(n, "contractId"), uuid(n, "vehicleId"), null, date);
            }
            JsonNode start = n.path("startDate");
            LocalDate startDate = start.isMissingNode() || start.isNull() ? null : LocalDate.parse(start.asString(null));
            if (startDate != null && (startDate.getYear() < 1970 || startDate.getYear() > 2200)) return null;
            return new VehicleCommand(uuid(n, "eventId"), type, uuid(n, "contractId"), uuid(n, "vehicleId"), startDate, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Throws on a missing or non-UUID field. */
    private static UUID uuid(JsonNode n, String field) {
        return UUID.fromString(n.path(field).asString(null));
    }
}
