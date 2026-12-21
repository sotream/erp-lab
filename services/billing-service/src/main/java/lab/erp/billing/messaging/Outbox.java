package lab.erp.billing.messaging;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lab.erp.messaging.OutboxWriter;
import org.springframework.stereotype.Component;

/** Billing's events over the shared {@link OutboxWriter}; joins the caller's transaction, ids only. */
@Component
public class Outbox {

    private final OutboxWriter writer;

    Outbox(OutboxWriter writer) {
        this.writer = writer;
    }

    /** @param type {@code FinalInvoiceIssued}; the key is the contract id. */
    public void event(String type, UUID contractId, UUID invoiceId) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("contractId", contractId.toString());
        fields.put("invoiceId", invoiceId.toString());
        writer.append(MessagingConfig.BILLING_EVENTS, contractId.toString(), type, fields);
    }
}
