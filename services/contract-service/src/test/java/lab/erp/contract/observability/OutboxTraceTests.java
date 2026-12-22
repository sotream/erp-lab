package lab.erp.contract.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lab.erp.contract.SettableClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the messaging delta on contract-service (add-observability task 3.1): message written during a
 * request, consumer continues the trace, row without a trace context, and one {@code erp_outbox_unsent} series at 0.
 * Test names follow the scenario names.
 *
 * <p>Pinned: gauge {@code erp.outbox.unsent} -> Prometheus {@code erp_outbox_unsent} (design D8). Topics
 * {@code fleet.vehicle-commands} (ReserveVehicle, key vehicleId), {@code fleet.vehicle-events} (test producer,
 * key contractId), {@code contract.contract-events} (ContractSigned, key contractId). The header is the W3C
 * {@code traceparent}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class OutboxTraceTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final String CONTRACT_EVENTS = "contract.contract-events";
    static final String T = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String T2 = "0af7651916cd43dd8448eb211c80319c";
    static final Pattern TRACEPARENT = Pattern.compile("00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}");

    // ---- customer-service stub (prepare needs it) ----

    static final HttpServer STUB = startStub();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/", ex -> {
                String path = ex.getRequestURI().getPath();
                String customer = "11111111-2222-4333-8444-555555555555";
                String body;
                if (path.startsWith("/api/applications/")) {
                    body = """
                            {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                             "model":"Golf","listPrice":"24000.00"},"termMonths":48,"downPayment":"4800.00","status":"APPROVED",
                             "version":1,"monthlyIncome":"4000.00","reasons":[],"score":700}"""
                            .formatted(path.substring("/api/applications/".length()), customer, UUID.randomUUID());
                } else {
                    body = """
                            {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                             "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(customer);
                }
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void stubUrl(DynamicPropertyRegistry r) {
        r.add("customer-service.url", () -> "http://127.0.0.1:" + STUB.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() { STUB.stop(0); }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaContainer kafka;

    // ---- helpers ----

    RestClient http() { return RestClient.create("http://localhost:" + port); }

    static String sales() { return TestJwt.token("sales", "sales"); }

    /** Prepares a draft and signs it (start date moved ahead); returns the SIGNING contract. */
    JsonNode sign(String traceparent) {
        RestClient http = http();
        String body = http.post().uri("/api/contracts").header("Authorization", "Bearer " + sales())
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(UUID.randomUUID()))
                .retrieve().body(String.class);
        JsonNode draft = JSON.readTree(body);
        String id = draft.get("id").asString();
        jdbc.update("update contract set start_date = current_date + 30 where id = ?::uuid", id);
        long version = JSON.readTree(http.get().uri("/api/contracts/" + id)
                .header("Authorization", "Bearer " + sales()).retrieve().body(String.class)).get("version").asLong();
        var req = http.post().uri("/api/contracts/" + id + "/sign").header("Authorization", "Bearer " + sales())
                .contentType(MediaType.APPLICATION_JSON).body("{\"version\":" + version + "}");
        if (traceparent != null) req.header("traceparent", traceparent);
        return JSON.readTree(req.retrieve().body(String.class));
    }

    Properties consumerProps() {
        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        c.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        c.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        return c;
    }

    /** First record on the topic with this key whose payload has this type. */
    ConsumerRecord<String, String> awaitRecord(String topic, String key, String type) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
            consumer.subscribe(List.of(topic));
            return await().atMost(Duration.ofSeconds(30)).until(() -> {
                for (var rec : consumer.poll(Duration.ofMillis(200))) {
                    if (key.equals(rec.key()) && rec.value().contains("\"" + type + "\"")) return rec;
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

    List<Double> unsentSeries() {
        String body = http().get().uri("/actuator/prometheus").retrieve().body(String.class);
        return body.lines().filter(l -> l.startsWith("erp_outbox_unsent"))
                .map(l -> Double.parseDouble(l.substring(l.lastIndexOf(' ') + 1))).toList();
    }

    // ---- Message written during a request ----

    @Test
    void messageWrittenDuringARequest() {
        JsonNode c = sign("00-" + T + "-00f067aa0ba902b7-01");
        String vehicle = c.get("vehicle").get("id").asString();

        assertThat(traceIdOf(awaitRecord(COMMANDS, vehicle, "ReserveVehicle"))).isEqualTo(T);
    }

    // ---- Consumer continues the trace ----

    @Test
    void consumerContinuesTheTrace() throws Exception {
        JsonNode c = sign(null);
        String id = c.get("id").asString();
        String vehicle = c.get("vehicle").get("id").asString();
        awaitRecord(COMMANDS, vehicle, "ReserveVehicle"); // saga is waiting for the reply

        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(p)) {
            String value = ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"VehicleReserved\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                    + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(UUID.randomUUID(), id, vehicle);
            producer.send(new ProducerRecord<>(EVENTS, null, id, value, List.of(new RecordHeader("traceparent",
                    ("00-" + T2 + "-b7ad6b7169203331-01").getBytes(StandardCharsets.UTF_8))))).get();
        }

        assertThat(traceIdOf(awaitRecord(CONTRACT_EVENTS, id, "ContractSigned"))).isEqualTo(T2);
    }

    // ---- Row without a trace context ----

    @Test
    void rowWithoutATraceContext() {
        UUID eventId = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String payload = ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"ReserveVehicle\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\",\"startDate\":\"2027-01-15\"}")
                .formatted(eventId, UUID.randomUUID(), key);
        jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at) values (?, ?, ?, ?, now())",
                eventId, COMMANDS, key, payload);
        try {
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                    "select sent_at is not null from outbox where event_id = ?", Boolean.class, eventId))
                    .as("marked sent").isTrue());
            String trace = traceIdOf(awaitRecord(COMMANDS, key, "ReserveVehicle"));
            assertThat(trace).as("a new trace id").isNotEqualTo("0".repeat(32)).isNotEqualTo(T).isNotEqualTo(T2);
        } finally {
            jdbc.update("delete from outbox where event_id = ?", eventId);
        }
        // Sending a null-context row already works (Kafka's own producer span starts a trace), so this scenario is
        // red only through the column that task 3.2 adds: the row's "no stored context" is a null in it.
        assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_name = 'outbox'",
                String.class)).as("outbox columns").contains("traceparent");
    }

    // ---- Nothing to send ----

    @Test
    void nothingToSend() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(unsentSeries()).as("erp_outbox_unsent series").containsExactly(0.0));
    }
}
