package lab.erp.contract.contract;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lab.erp.contract.messaging.MessagingConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lab.erp.tenancy.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses and validates fleet replies; malformed records are skipped and logged without the payload. */
@Component
class VehicleEventListener {

    private static final Logger log = LoggerFactory.getLogger(VehicleEventListener.class);
    private static final Set<String> TYPES = Set.of("VehicleReserved", "VehicleReservationRejected", "VehicleReturned",
            "VehicleSwapped", "VehicleSold", "VehicleSaleRejected");

    private static final Set<String> REASONS = Set.of("NOT_IN_STOCK", "NOT_FOUND");

    private static final Set<String> SALE_REASONS = Set.of("NOT_FOUND", "NOT_HELD", "RETURNED");

    private static final Pattern VIN = Pattern.compile("[A-HJ-NPR-Z0-9]{17}");

    private final JsonMapper json;
    private final ReplyEventHandler handler;
    private final String defaultTenant;

    VehicleEventListener(JsonMapper json, ReplyEventHandler handler, @Value("${erp.tenancy.default-tenant}") String defaultTenant) {
        this.json = json;
        this.handler = handler;
        this.defaultTenant = defaultTenant;
    }

    @KafkaListener(topics = MessagingConfig.EVENTS) // group id: spring.kafka.consumer.group-id
    void onMessage(ConsumerRecord<String, String> record) {
        ReplyEvent event = parse(record.value());
        if (event == null) {
            // Neither payload nor type: both come from the sender and may carry anything.
            log.warn("Skipping malformed message {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        // ponytail: messages carry no tenant yet, so they run as the default tenant (ADR 0024, replaced by tenant-events)
        boolean[] applied = new boolean[1];
        TenantContext.runAs(defaultTenant, () -> applied[0] = handler.handle(event));
        if (!applied[0]) {
            // Ids only: the payload of a stuck swap is never logged (design D2, D7).
            log.error("Stuck swap {}-{}@{}: contract {} swap {} vehicle {} to {} was not applied", record.topic(),
                    record.partition(), record.offset(), event.contractId(), event.swap().swapId(),
                    event.vehicleId(), event.swap().newVehicleId());
        }
    }

    private ReplyEvent parse(String value) {
        try {
            JsonNode n = json.readTree(value);
            String type = n.path("type").asString(null);
            if (type == null || !TYPES.contains(type)) {
                return null;
            }
            String reason = n.path("reason").asString(null);
            if (type.equals("VehicleReservationRejected") && !REASONS.contains(reason)) {
                return null;
            }
            if (type.equals("VehicleSaleRejected") && !SALE_REASONS.contains(reason)) {
                return null;
            }
            return new ReplyEvent(uuid(n, "eventId"), type, uuid(n, "contractId"), uuid(n, "vehicleId"), reason,
                    type.equals("VehicleReturned") ? uuid(n, "returnId") : null, null,
                    type.equals("VehicleSwapped") ? swap(n) : null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Strict (design D7): throws on anything that is not exactly a valid swap, and on a swap to the same car. */
    private static ReplyEvent.Swap swap(JsonNode n) {
        UUID newVehicleId = uuid(n, "newVehicleId");
        if (newVehicleId.equals(uuid(n, "vehicleId"))) throw new IllegalArgumentException();
        LocalDate date = LocalDate.parse(text(n, "swapDate"));
        if (date.getYear() < 1970 || date.getYear() > 2200) throw new IllegalArgumentException();
        String vin = text(n, "newVin");
        if (!VIN.matcher(vin).matches()) throw new IllegalArgumentException();
        return new ReplyEvent.Swap(uuid(n, "swapId"), newVehicleId, vin, name(n, "newMake"), name(n, "newModel"),
                date, km(n, "odometerKm"), km(n, "newStartKm"));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (!v.isString()) throw new IllegalArgumentException();
        return v.asString();
    }

    /** 1 to 60 characters, not blank, no control characters. */
    private static String name(JsonNode n, String field) {
        String s = text(n, field);
        if (s.isBlank() || s.codePointCount(0, s.length()) > 60 || s.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return s;
    }

    /** A JSON integer from 0 to 2,000,000; a string or a decimal is rejected. */
    private static int km(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (!v.isInt() && !v.isLong()) throw new IllegalArgumentException();
        long km = v.asLong();
        if (km < 0 || km > 2_000_000) throw new IllegalArgumentException();
        return (int) km;
    }

    /** Throws on a missing or non-UUID field. */
    static UUID uuid(JsonNode n, String field) {
        return UUID.fromString(n.path(field).asString(null));
    }
}
