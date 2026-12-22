package lab.erp.contract.contract;

import lab.erp.contract.messaging.MessagingConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lab.erp.messaging.MessageTenant;
import lab.erp.tenancy.TenantContext;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses Billing's {@code FinalInvoiceIssued}; malformed records are skipped and logged without the payload. */
@Component
class BillingEventListener {

    private static final Logger log = LoggerFactory.getLogger(BillingEventListener.class);

    private final JsonMapper json;
    private final ReplyEventHandler handler;
    BillingEventListener(JsonMapper json, ReplyEventHandler handler) {
        this.json = json;
        this.handler = handler;
    }

    @KafkaListener(topics = MessagingConfig.BILLING_EVENTS)
    void onMessage(ConsumerRecord<String, String> record) {
        ReplyEvent event = parse(record.value());
        String tenant = MessageTenant.of(json, record.value());
        if (event == null || tenant == null) {
            log.warn("Skipping malformed message {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        TenantContext.runAs(tenant, () -> handler.handle(event));
    }

    private ReplyEvent parse(String value) {
        try {
            JsonNode n = json.readTree(value);
            if (!"FinalInvoiceIssued".equals(n.path("type").asString(null))) {
                return null;
            }
            return new ReplyEvent(VehicleEventListener.uuid(n, "eventId"), "FinalInvoiceIssued",
                    VehicleEventListener.uuid(n, "contractId"), null, null, null,
                    VehicleEventListener.uuid(n, "invoiceId"), null);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
