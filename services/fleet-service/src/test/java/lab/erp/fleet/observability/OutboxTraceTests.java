package lab.erp.fleet.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lab.erp.fleet.TestSpans;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Scenarios of the messaging delta on fleet-service (add-observability task 3.1): resent row keeps its trace, idle
 * relay, outbox gauge 0/1/0, plus the pin of the consumer lag series. Test names follow the scenario names.
 *
 * <p>Pinned names: gauge {@code erp.outbox.unsent} -> Prometheus {@code erp_outbox_unsent} (design D8). Consumer lag:
 * Boot binds the Kafka client metrics of its consumer factory; the client metric
 * {@code records-lag} of group {@code consumer-fetch-manager-metrics} becomes Micrometer
 * {@code kafka.consumer.fetch.manager.records.lag}, Prometheus {@code kafka_consumer_fetch_manager_records_lag}
 * with tag {@code topic}.
 *
 * <p>Outbox column added by task 3.2: {@code outbox.traceparent text} (design D2), holding a W3C traceparent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, TestSpans.Config.class})
class OutboxTraceTests {

    static final String EVENTS = "fleet.vehicle-events";
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final Pattern TRACEPARENT = Pattern.compile("00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}");
    static final String LAG_SERIES = "kafka_consumer_fetch_manager_records_lag";

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaContainer kafka;
    RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        TestSpans.EXPORTER.reset();
    }

    // ---- helpers ----

    String scrape() {
        return http.get().uri("/actuator/prometheus").retrieve().body(String.class);
    }

    /** Values of every {@code erp_outbox_unsent} sample line (with or without tags). */
    List<Double> unsentSeries() {
        return scrape().lines().filter(l -> l.startsWith("erp_outbox_unsent"))
                .map(l -> Double.parseDouble(l.substring(l.lastIndexOf(' ') + 1))).toList();
    }

    static String reserved(UUID eventId, String contract) {
        return ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"VehicleReserved\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(eventId, contract, UUID.randomUUID());
    }

    /** A record the producer refuses (larger than max.request.size), as in {@code brokerUnavailable}. */
    static String tooBig(String good) {
        return good.substring(0, good.length() - 1) + ",\"pad\":\"" + "x".repeat(2_000_000) + "\"}";
    }

    void insertStuck(UUID eventId, String contract, String traceparent) {
        String payload = tooBig(reserved(eventId, contract));
        if (traceparent == null) {
            jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at) "
                    + "values (?, ?, ?, ?, now())", eventId, EVENTS, contract, payload);
        } else {
            jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at, traceparent) "
                    + "values (?, ?, ?, ?, now(), ?)", eventId, EVENTS, contract, payload, traceparent);
        }
    }

    void fix(UUID eventId, String contract) {
        jdbc.update("update outbox set payload = ? where event_id = ?", reserved(eventId, contract), eventId);
    }

    ConsumerRecord<String, String> awaitRecord(String topic, String key) {
        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        c.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        c.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(c)) {
            consumer.subscribe(List.of(topic));
            return await().atMost(Duration.ofSeconds(20)).until(() -> {
                for (var rec : consumer.poll(Duration.ofMillis(200))) {
                    if (key.equals(rec.key())) return rec;
                }
                return null;
            }, rec -> rec != null);
        }
    }

    static String traceIdOf(ConsumerRecord<String, String> rec) {
        Header h = rec.headers().lastHeader("traceparent");
        assertThat(h).as("traceparent header of the record").isNotNull();
        Matcher m = TRACEPARENT.matcher(new String(h.value(), StandardCharsets.UTF_8));
        assertThat(m.matches()).as("W3C traceparent").isTrue();
        return m.group(1);
    }

    // ---- Resent row keeps its trace ----

    @Test
    void resentRowKeepsItsTrace() {
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_name = 'outbox'",
                String.class)).as("outbox columns").contains("traceparent");
        UUID eventId = UUID.randomUUID();
        String contract = UUID.randomUUID().toString();
        insertStuck(eventId, contract, "00-" + TRACE + "-00f067aa0ba902b7-01");
        try {
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(
                    jdbc.queryForObject("select sent_at is null from outbox where event_id = ?", Boolean.class, eventId))
                    .as("unsent while refused").isTrue());
            fix(eventId, contract);
            assertThat(traceIdOf(awaitRecord(EVENTS, contract))).isEqualTo(TRACE);
        } finally {
            jdbc.update("delete from outbox where event_id = ?", eventId);
        }
    }

    // ---- Idle relay ----

    @Test
    void idleRelay() {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "select count(*) from outbox where sent_at is null", Integer.class) == 0);
        TestSpans.EXPORTER.reset();

        // relay interval is 500 ms: several runs
        await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> assertThat(
                TestSpans.spans().stream().map(TestSpans::describe).toList()).as("exported spans").isEmpty());
    }

    // ---- Unsent outbox rows are measured ----

    @Test
    void nothingToSend() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(unsentSeries()).as("erp_outbox_unsent series").containsExactly(0.0));
    }

    @Test
    void aRowCannotBeSent() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(unsentSeries()).as("before").containsExactly(0.0));
        UUID eventId = UUID.randomUUID();
        String contract = UUID.randomUUID().toString();
        insertStuck(eventId, contract, null);
        try {
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10)).untilAsserted(
                    () -> assertThat(unsentSeries()).as("while stuck").containsExactly(1.0));
            fix(eventId, contract);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(
                    () -> assertThat(unsentSeries()).as("after fix").containsExactly(0.0));
        } finally {
            jdbc.update("delete from outbox where event_id = ?", eventId);
        }
    }

    // ---- Consumer lag series (pins the name) ----
    // The client creates the per-partition records-lag meters lazily and Micrometer's KafkaClientMetrics rebinds new
    // meters about once a minute (not configurable), so the await must outlast one rebind.

    @Test
    void consumerLagSeries() {
        await().atMost(Duration.ofSeconds(100)).untilAsserted(() -> assertThat(scrape().lines())
                .as(LAG_SERIES + " for " + COMMANDS)
                .anySatisfy(l -> assertThat(l).startsWith(LAG_SERIES + "{").contains("topic=\"" + COMMANDS + "\"")));
    }
}
