package lab.erp.billing.contracts;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import lab.erp.billing.messaging.MessagingConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses and validates contract events; malformed records are skipped and logged without the payload. */
@Component
class ContractEventListener {

    private static final Logger log = LoggerFactory.getLogger(ContractEventListener.class);
    private static final Set<String> TYPES = Set.of("ContractSigned", "ContractCancelled", "ContractReturned",
            "ContractVehicleSwapped", "ContractBoughtOut");

    private final JsonMapper json;
    private final ContractEventHandler handler;
    private final ContractClient contracts;
    private final FleetClient fleet;

    private final String defaultTenant;

    ContractEventListener(JsonMapper json, ContractEventHandler handler, ContractClient contracts, FleetClient fleet,
            @org.springframework.beans.factory.annotation.Value("${erp.tenancy.default-tenant}") String defaultTenant) {
        this.defaultTenant = defaultTenant;
        this.json = json;
        this.handler = handler;
        this.contracts = contracts;
        this.fleet = fleet;
    }

    @KafkaListener(topics = MessagingConfig.CONTRACT_EVENTS) // group id: spring.kafka.consumer.group-id
    void onMessage(ConsumerRecord<String, String> record) {
        // Interim: the event has no tenant yet (ADR 0024), so every message is handled as the default tenant.
        lab.erp.tenancy.TenantContext.runAs(defaultTenant, () -> handle(record));
    }

    private void handle(ConsumerRecord<String, String> record) {
        ContractEvent event = parse(record.value());
        if (event == null) {
            // Neither payload nor type: both come from the sender and may carry anything.
            log.warn("Skipping malformed message {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        if (event.type().equals("ContractCancelled")) {
            handler.cancelled(event);
            return;
        }
        if (event.type().equals("ContractReturned")) {
            returned(event, record);
            return;
        }
        if (event.type().equals("ContractVehicleSwapped")) {
            swapped(event, record);
            return;
        }
        if (event.type().equals("ContractBoughtOut")) {
            boughtOut(event, record);
            return;
        }
        // The read happens outside the transaction; a throw here retries the record.
        boolean known = handler.alreadyKnown(event);
        ContractData contract = known ? null : contracts.read(event.contractId());
        if (!known && contract == null) {
            log.warn("Skipping contract {} at {}-{}@{}: unknown, or its answer failed the check", event.contractId(),
                    record.topic(), record.partition(), record.offset());
        }
        handler.signed(event, contract);
    }

    /** Reads happen outside the transaction; a throw retries the record and re-reads both (idempotent). */
    private void returned(ContractEvent event, ConsumerRecord<String, String> record) {
        if (handler.returnedKnown(event, position(record))) return;
        ContractData contract = contracts.read(event.contractId());
        FleetReturn ret = contract != null && returnable(contract, event) ? fleet.read(event.returnId()) : null;
        if (ret != null && !(ret.id().equals(event.returnId()) && ret.contractId().equals(event.contractId())
                && ret.vehicleId().equals(contract.vehicleId())
                && !contract.startDate().isAfter(ret.returnDate()))) {
            ret = null;
        }
        if (handler.returned(event, contract, ret)) { // true only when this call recorded the skip
            // ERROR, not WARN: a skip leaves the saga stuck (contract RETURNING, vehicle LEASED). Ids and offsets only.
            log.error("Skipping ContractReturned for contract {} at {}-{}@{}: contract or return unknown or failed "
                    + "the check, or the contract was bought out; the return saga is stuck", event.contractId(), record.topic(), record.partition(),
                    record.offset());
        }
    }

    /** A 404 or a failed check skips; other read failures throw and retry the record (design D8). */
    private void boughtOut(ContractEvent event, ConsumerRecord<String, String> record) {
        if (handler.boughtOutKnown(event)) return;
        ContractData contract = contracts.read(event.contractId());
        if (contract != null && !buyable(contract)) contract = null;
        if (handler.boughtOut(event, contract)) { // true only when this call recorded the skip
            // ids and offsets only
            log.error("Skipping ContractBoughtOut for contract {} at {}: contract unknown or failed the check, or it "
                    + "has a closing invoice; no buyout invoice", event.contractId(), position(record));
        }
    }

    private static String position(ConsumerRecord<String, String> r) {
        return r.topic() + "-" + r.partition() + "@" + r.offset();
    }

    private static boolean buyable(ContractData c) {
        return (c.status().equals("BUYING_OUT") || c.status().equals("CLOSED")) && c.buyoutDate() != null
                && c.residualValue() != null && c.monthlyPayment() != null && c.schedule().size() >= 2
                && !c.buyoutDate().isBefore(c.schedule().get(c.schedule().size() - 2).dueDate())
                && c.schedule().stream().allMatch(r -> r.principal() != null);
    }

    /** Reads happen outside the transaction; a throw retries the record and re-reads both (idempotent). */
    private void swapped(ContractEvent event, ConsumerRecord<String, String> record) {
        if (handler.swappedKnown(event)) return;
        ContractData contract = contracts.read(event.contractId());
        FleetSwap swap = contract != null && swappable(contract, event) ? fleet.swap(event.swapId()) : null;
        if (swap != null && !(swap.id().equals(event.swapId()) && swap.contractId().equals(event.contractId())
                && !contract.startDate().isAfter(swap.swapDate()))) {
            swap = null;
        }
        if (handler.swapped(event, contract, swap)) { // true only when this call recorded the skip
            // ids and offsets only
            log.error("Skipping ContractVehicleSwapped for contract {} at {}-{}@{}: contract or swap unknown or failed "
                    + "the check; no swap invoice", event.contractId(), record.topic(), record.partition(), record.offset());
        }
    }

    private static boolean swappable(ContractData c, ContractEvent e) {
        return List.of("SIGNED", "BUYING_OUT", "RETURNING", "CLOSED").contains(c.status()) && c.swapIds().contains(e.swapId())
                && c.startDate() != null && c.startDate().getYear() >= 1970 && c.startDate().getYear() <= 2200
                && c.kmPerYear() != null && c.kmPerYear() >= 10000 && c.kmPerYear() <= 50000;
    }

    private static boolean returnable(ContractData c, ContractEvent e) {
        return (c.status().equals("RETURNING") || c.status().equals("CLOSED")) && e.returnId().equals(c.returnId())
                && c.vehicleId() != null && c.startDate() != null
                && c.startDate().getYear() >= 1970 && c.startDate().getYear() <= 2200 && c.kmPerYear() != null && c.kmPerYear() >= 10000
                && c.kmPerYear() <= 50000
                && c.monthlyPayment() != null
                && c.schedule().stream().allMatch(r -> r.principal() != null);
    }

    private ContractEvent parse(String value) {
        try {
            JsonNode n = json.readTree(value);
            String type = n.path("type").asString(null);
            if (type == null || !TYPES.contains(type)) return null;
            return new ContractEvent(uuid(n, "eventId"), type, uuid(n, "contractId"),
                    type.equals("ContractReturned") ? uuid(n, "returnId") : null,
                    type.equals("ContractVehicleSwapped") ? uuid(n, "swapId") : null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Throws on a missing or non-UUID field. */
    private static UUID uuid(JsonNode n, String field) {
        return UUID.fromString(n.path(field).asString(null));
    }
}
