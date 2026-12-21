package lab.erp.billing.contracts;

import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Black box: events go to the Kafka topic, the contract service and Keycloak are {@link ContractStub}, and the
 * results are read from the billing tables and the captured log. All records use partition 0, so one stuck read
 * blocks every later record, as in production.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, SettableClockConfig.class})
abstract class ContractEventsTestBase {

    static final String TOPIC = "contract.contract-events";
    static final ContractStub STUB = new ContractStub();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", STUB::baseUrl);
        r.add("FLEET_SERVICE_URL", STUB::baseUrl);
        r.add("KEYCLOAK_INTERNAL_URL", STUB::baseUrl);
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> ContractStub.CLIENT_SECRET);
        r.add("erp.billing.job.cron", () -> "-");
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcTemplate jdbc;

    final CapturedLog log = new CapturedLog();

    @BeforeEach
    void attachLog() {
        log.setContext(((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).getLoggerContext());
        log.start();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).addAppender(log);
    }

    /** Unknown contracts answer "Contract not found", so a stuck record is skipped and the barrier gets through. */
    @AfterEach
    void releaseAndDrain() {
        STUB.clear();
        ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).detachAppender(log);
        try {
            barrier(Duration.ofSeconds(4));
        } catch (RuntimeException ignored) {
            // red phase: nothing consumes the topic
        }
    }

    static final class CapturedLog extends AppenderBase<ILoggingEvent> {
        final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

        @Override protected void append(ILoggingEvent e) { events.add(e); }

        List<String> messages() { return events.stream().map(ILoggingEvent::getFormattedMessage).toList(); }

        List<String> errors() {
            return events.stream().filter(e -> e.getLevel() == Level.ERROR).map(ILoggingEvent::getFormattedMessage).toList();
        }

        String all() { return String.join("\n", messages()); }
    }

    // ---- publishing ----

    record Sent(UUID eventId, long offset) {}

    static String event(String type, UUID eventId, UUID contractId) {
        return "{\"tenantId\":\"acme\",\"eventId\":\"" + eventId + "\",\"type\":\"" + type + "\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"" + contractId + "\"}";
    }

    long sendRaw(String key, String value) {
        try {
            return kafka.send(new ProducerRecord<>(TOPIC, 0, key, value)).get().getRecordMetadata().offset();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Sent send(String type, UUID eventId, UUID contractId) {
        return new Sent(eventId, sendRaw(contractId.toString(), event(type, eventId, contractId)));
    }

    Sent signed(UUID contractId) { return send("ContractSigned", UUID.randomUUID(), contractId); }

    Sent cancelled(UUID contractId) { return send("ContractCancelled", UUID.randomUUID(), contractId); }

    /** Publishes a signed event for an unknown contract and waits until it was handled: everything before is done. */
    void barrier() { barrier(Duration.ofSeconds(12)); }

    void barrier(Duration timeout) {
        Sent s = signed(UUID.randomUUID());
        await().atMost(timeout).until(() -> processed(s.eventId()));
    }

    // ---- reading ----

    boolean processed(UUID eventId) {
        return jdbc.queryForObject("select count(*) from processed_event where event_id = ?", Integer.class, eventId) > 0;
    }

    int invoiceCount(UUID contractId) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ?", Integer.class, contractId);
    }

    int count(UUID contractId, String status) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and status = ?",
                Integer.class, contractId, status);
    }

    List<Map<String, Object>> invoices(UUID contractId) {
        return jdbc.queryForList("select * from invoice where contract_id = ? order by installment", contractId);
    }

    Map<String, Object> invoice(UUID contractId, int installment) {
        return jdbc.queryForMap("select * from invoice where contract_id = ? and installment = ?", contractId, installment);
    }

    void awaitInvoices(UUID contractId, int n) {
        await().atMost(Duration.ofSeconds(12)).until(() -> invoiceCount(contractId) == n);
    }

    /** Signed contract with {@code rows} 100.00 installments; waits for its invoices. */
    UUID seedSigned(int rows) {
        UUID id = UUID.randomUUID();
        STUB.always(id, ContractStub.Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Seed Leasing GmbH",
                ContractStub.simpleRows(rows))));
        signed(id);
        awaitInvoices(id, rows);
        return id;
    }
}
