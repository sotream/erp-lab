package lab.erp.billing.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import lab.erp.billing.TestSpans;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.context.annotation.Import;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Scenario "Service-to-service call keeps the trace" on billing-service (add-observability task 2.1): a message
 * carrying a {@code traceparent} is handled in that trace, so the reads of the contract and of the return, which
 * the existing {@link ContractStub} serves, carry the same trace id. The records are sent with a plain Kafka
 * producer so that only the header written here travels.
 */
@AutoConfigureTracing
@Import(TestSpans.Config.class)
class ObservabilityTests extends ContractEventsTestBase {

    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";

    @Autowired KafkaContainer kafkaContainer;

    void sendWithTrace(UUID contractId, String type, String extra) throws Exception {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        String value = ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"%s\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\"%s}").formatted(UUID.randomUUID(), type, contractId, extra);
        try (var producer = new KafkaProducer<String, String>(p)) {
            producer.send(new ProducerRecord<>(TOPIC, 0, contractId.toString(), value,
                    List.of(new RecordHeader("traceparent", PARENT.getBytes(StandardCharsets.UTF_8))))).get();
        }
    }

    @Test
    void serviceToServiceCallKeepsTheTraceOnTheContractRead() throws Exception {
        UUID id = UUID.randomUUID();
        STUB.always(id, ContractStub.Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Trace Leasing GmbH",
                ContractStub.simpleRows(2))));

        sendWithTrace(id, "ContractSigned", "");

        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.readsOf(id) > 0);
        assertThat(STUB.contractTraceparents.get(id)).as("traceparent of the contract read")
                .allSatisfy(h -> assertThat(h).startsWith("00-" + TRACE + "-"));
    }

    @Test
    void serviceToServiceCallKeepsTheTraceOnTheReturnRead() throws Exception {
        UUID contract = UUID.randomUUID();
        UUID ret = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        STUB.always(contract, ContractStub.Answer.ok(ContractStub.contractAfterReturn(contract, "RETURNING", ret,
                vehicle, "2027-01-01", 15000, ContractStub.simpleRows(3))));
        STUB.alwaysReturn(ret, ContractStub.Answer.ok(ContractStub.fleetReturn(ret, contract, vehicle, "2027-08-15", 12,
                11262, List.of(new ContractStub.Damage("Scratched rear bumper", "350.00")))));

        sendWithTrace(contract, "ContractReturned", ",\"returnId\":\"" + ret + "\"");

        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.fleetReadsOf(ret) > 0);
        assertThat(STUB.contractTraceparents.get(contract)).as("traceparent of the contract read")
                .allSatisfy(h -> assertThat(h).startsWith("00-" + TRACE + "-"));
        assertThat(STUB.returnTraceparents.get(ret)).as("traceparent of the return read")
                .allSatisfy(h -> assertThat(h).startsWith("00-" + TRACE + "-"));
    }
}
