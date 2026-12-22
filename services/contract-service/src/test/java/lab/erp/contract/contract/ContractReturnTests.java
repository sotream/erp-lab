package lab.erp.contract.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import lab.erp.contract.SettableClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of add-vehicle-return, specs/contracts: "Vehicle returned", "Contract closed after the final invoice",
 * "Billing replies are applied once", "Contract shows its return", and the changed "Cancel a contract", "Find
 * contracts", "Duplicate and late replies", "Contract events and outbox", "Contract events for Billing". Test names
 * map to scenario names. Producers: {@code fleet.vehicle-events} (VehicleReserved, VehicleReturned, key = contractId)
 * and {@code billing.billing-events} (FinalInvoiceIssued, key = contractId). Consumers: {@code
 * fleet.vehicle-commands} (key = vehicleId) and {@code contract.contract-events} (key = contractId). Clock:
 * Europe/Berlin, today 2026-12-15. Catalog: docs/events/{ContractReturned,ReserveVehicle,ReleaseVehicle}.json.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class ContractReturnTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String CONTRACT_EVENTS = "contract.contract-events";
    static final String VEHICLE_EVENTS = "fleet.vehicle-events";
    static final String BILLING_EVENTS = "billing.billing-events";

    record Resp(int status, String raw, JsonNode body) {}

    record Msg(String key, String raw, JsonNode json) {}

    // ---- customer-service stub (prepare needs it) ----

    static final Map<String, String> APPS = new ConcurrentHashMap<>();
    static final Map<String, String> CUSTOMERS = new ConcurrentHashMap<>();
    static final HttpServer STUB = startStub();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/", ex -> {
                String path = ex.getRequestURI().getPath();
                String body = null;
                if (path.startsWith("/api/applications/")) body = APPS.get(path.substring("/api/applications/".length()));
                if (path.startsWith("/api/customers/")) body = CUSTOMERS.get(path.substring("/api/customers/".length()));
                byte[] out = (body == null ? "{\"title\":\"Not Found\",\"status\":404}" : body).getBytes();
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(body == null ? 404 : 200, out.length);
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

    static String approvedApp(String customerId) {
        CUSTOMERS.put(customerId, """
                {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                 "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(customerId));
        String id = UUID.randomUUID().toString();
        APPS.put(id, """
                {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                 "model":"Golf","listPrice":"24000.00"},"termMonths":48,"downPayment":"4800.00","status":"APPROVED",
                 "version":1,"monthlyIncome":"4000.00","reasons":[],"score":700}"""
                .formatted(id, customerId, UUID.randomUUID()));
        return id;
    }

    // ---- plumbing ----

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaContainer kafka;
    RestClient http;
    KafkaProducer<String, String> producer;
    KafkaConsumer<String, String> consumer;
    Thread poller;
    volatile boolean polling;
    final List<Msg> out = new CopyOnWriteArrayList<>(); // commands and contract events; types never overlap

    @BeforeEach
    void setUp() {
        SettableClockConfig.CLOCK.setDate("2026-12-15");
        http = RestClient.create("http://localhost:" + port);

        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer = new KafkaProducer<>(p);

        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        c.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        c.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        consumer = new KafkaConsumer<>(c);
        consumer.subscribe(List.of(COMMANDS, CONTRACT_EVENTS));
        polling = true;
        poller = Thread.ofPlatform().daemon().start(() -> {
            while (polling) {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    JsonNode j = null;
                    try {
                        j = JSON.readTree(r.value());
                    } catch (Exception ignored) {
                        // assertions will report it
                    }
                    out.add(new Msg(r.key(), r.value(), j));
                });
            }
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        polling = false;
        poller.join(5000);
        consumer.close();
        producer.close();
    }

    Resp call(String method, String uri, String json, String token) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(uri);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            JsonNode node = null;
            try {
                node = text.isBlank() ? null : JSON.readTree(text);
            } catch (Exception notJson) {
                // assertions will report it
            }
            return new Resp(res.getStatusCode().value(), text, node);
        });
    }

    static String sales() { return TestJwt.token("sales", "sales"); }

    static String billing() { return TestJwt.token("service-account-erp-billing", "billing-service"); }

    Resp get(String id) { return call("GET", "/api/contracts/" + id, null, sales()); }

    Resp cancel(String id, long version) {
        return call("POST", "/api/contracts/" + id + "/cancel",
                "{\"version\":%d,\"reason\":\"Customer changed the car\"}".formatted(version), sales());
    }

    JsonNode draft(String startDate) {
        String app = approvedApp(UUID.randomUUID().toString());
        Resp r = call("POST", "/api/contracts",
                "{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(app), sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        String id = r.body().get("id").asString();
        jdbc.update("update contract set start_date = ?::date where id = ?::uuid", startDate, id);
        return get(id).body();
    }

    String vehicleOf(JsonNode c) { return c.get("vehicle").get("id").asString(); }

    String status(String id) { return get(id).body().get("status").asString(); }

    long version(String id) { return get(id).body().get("version").asLong(); }

    JsonNode signing() {
        JsonNode d = draft("2026-12-20");
        Resp r = sign(d);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        return r.body();
    }

    Resp sign(JsonNode d) {
        return call("POST", "/api/contracts/" + d.get("id").asString() + "/sign",
                "{\"version\":" + d.get("version").asLong() + "}", sales());
    }

    RecordMetadata send(String topic, String key, String payload) {
        try {
            return producer.send(new ProducerRecord<>(topic, key, payload)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String envelope(String type, String eventId, String contractId, String rest) {
        return """
                {"tenantId":"acme","eventId":"%s","type":"%s","occurredAt":"2026-12-15T10:00:00Z","contractId":"%s"%s}"""
                .formatted(eventId, type, contractId, rest);
    }

    void reserved(JsonNode c) {
        String id = c.get("id").asString();
        send(VEHICLE_EVENTS, id, envelope("VehicleReserved", UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleOf(c) + "\""));
    }

    void rejected(JsonNode c) {
        String id = c.get("id").asString();
        send(VEHICLE_EVENTS, id, envelope("VehicleReservationRejected", UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleOf(c) + "\",\"reason\":\"NOT_IN_STOCK\""));
    }

    void returned(JsonNode c, String eventId, String returnId, String vehicleId) {
        String id = c.get("id").asString();
        send(VEHICLE_EVENTS, id, envelope("VehicleReturned", eventId, id,
                ",\"vehicleId\":\"" + vehicleId + "\",\"returnId\":\"" + returnId + "\""));
    }

    void returned(JsonNode c, String returnId) {
        returned(c, UUID.randomUUID().toString(), returnId, vehicleOf(c));
    }

    void invoiced(JsonNode c, String eventId, String invoiceId) {
        String id = c.get("id").asString();
        send(BILLING_EVENTS, id, envelope("FinalInvoiceIssued", eventId, id, ",\"invoiceId\":\"" + invoiceId + "\""));
    }

    void invoiced(JsonNode c, String invoiceId) { invoiced(c, UUID.randomUUID().toString(), invoiceId); }

    void awaitStatus(String id, String expected) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(status(id)).isEqualTo(expected));
    }

    JsonNode signed(String startDate) {
        JsonNode d = draft(startDate);
        Resp r = sign(d);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        JsonNode s = r.body();
        reserved(s);
        awaitStatus(s.get("id").asString(), "SIGNED");
        return s;
    }

    JsonNode signed() { return signed("2026-12-20"); }

    /** A RETURNING contract; the returned node is the SIGNED snapshot (ids, terms). */
    JsonNode returning(String returnId) {
        JsonNode s = signed();
        returned(s, returnId);
        awaitStatus(s.get("id").asString(), "RETURNING");
        return s;
    }

    JsonNode closed(String returnId, String invoiceId) {
        JsonNode s = returning(returnId);
        invoiced(s, invoiceId);
        awaitStatus(s.get("id").asString(), "CLOSED");
        return s;
    }

    List<Msg> outOf(String contractId, String type) {
        return out.stream().filter(m -> m.json() != null
                && contractId.equals(m.json().path("contractId").asString())
                && type.equals(m.json().path("type").asString())).toList();
    }

    void awaitOut(String contractId, String type, int n) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(outOf(contractId, type)).hasSize(n));
    }

    int outboxRows(String contractId, String type) {
        return jdbc.queryForObject(
                "select count(*) from outbox where payload::json->>'contractId' = ? and payload::json->>'type' = ?",
                Integer.class, contractId, type);
    }

    /** Status, version, and the count of outbox rows and published messages of one type stay as given. */
    void assertQuiet(String id, String status, long version, String... types) {
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode c = get(id).body();
            assertThat(c.get("status").asString()).isEqualTo(status);
            assertThat(c.get("version").asLong()).isEqualTo(version);
            for (String t : types) {
                assertThat(outboxRows(id, t)).as(t).isZero();
                assertThat(outOf(id, t)).as(t).isEmpty();
            }
        });
    }

    // ---- Vehicle returned ----

    @Test
    void signedContractIsReturned() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long before = version(id);
        String returnId = UUID.randomUUID().toString();
        returned(s, returnId);
        awaitStatus(id, "RETURNING");
        JsonNode c = get(id).body();
        assertThat(c.get("returnId").asString()).isEqualTo(returnId);
        assertThat(c.get("version").asLong()).isEqualTo(before + 1);
        awaitOut(id, "ContractReturned", 1);
        Msg m = outOf(id, "ContractReturned").get(0);
        assertThat(m.key()).isEqualTo(id);
        assertThat(m.json().get("returnId").asString()).isEqualTo(returnId);
    }

    @Test
    void returnedEventForACancelledContract() {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        assertThat(cancel(id, version(id)).status()).isEqualTo(200);
        returned(s, UUID.randomUUID().toString());
        assertQuiet(id, "CANCELLED", version(id), "ContractReturned");
    }

    @Test
    void wrongVehicle() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        returned(s, UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
        assertQuiet(id, "SIGNED", version(id), "ContractReturned");
    }

    @Test
    void returnedTwice() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String event = UUID.randomUUID().toString();
        String returnId = UUID.randomUUID().toString();
        returned(s, event, returnId, vehicleOf(s));
        returned(s, event, returnId, vehicleOf(s));
        awaitStatus(id, "RETURNING");
        long v = version(id);
        returned(s, UUID.randomUUID().toString(), returnId, vehicleOf(s));
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(version(id)).isEqualTo(v);
            assertThat(outOf(id, "ContractReturned")).hasSize(1);
            assertThat(outboxRows(id, "ContractReturned")).isEqualTo(1);
            assertThat(get(id).body().get("returnId").asString()).isEqualTo(returnId);
        });
    }

    @Test
    void reservedAndReturnedInOneBurst() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        reserved(s);
        returned(s, UUID.randomUUID().toString());
        awaitStatus(id, "RETURNING");
        awaitOut(id, "ContractSigned", 1);
        awaitOut(id, "ContractReturned", 1);
        List<String> order = jdbc.queryForList(
                "select payload::json->>'type' from outbox where payload::json->>'contractId' = ?"
                        + " and payload::json->>'type' in ('ContractSigned','ContractReturned') order by seq",
                String.class, id);
        assertThat(order).containsExactly("ContractSigned", "ContractReturned");
    }

    // ---- Contract closed after the final invoice ----

    @Test
    void closeOnTheFinalInvoice() {
        JsonNode s = returning(UUID.randomUUID().toString());
        String id = s.get("id").asString();
        String invoiceId = UUID.randomUUID().toString();
        invoiced(s, invoiceId);
        awaitStatus(id, "CLOSED");
        JsonNode c = get(id).body();
        assertThat(c.get("finalInvoiceId").asString()).isEqualTo(invoiceId);
        assertThat(Instant.parse(c.get("closedAt").asString())).isNotNull();
        awaitOut(id, "ReleaseVehicle", 1);
        assertThat(outOf(id, "ReleaseVehicle").get(0).key()).isEqualTo(vehicleOf(s));
        assertThat(outOf(id, "ReleaseVehicle").get(0).json().get("vehicleId").asString()).isEqualTo(vehicleOf(s));
    }

    @Test
    void lateOrRepeatedReply() {
        JsonNode closed = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        String closedId = closed.get("id").asString();
        awaitOut(closedId, "ReleaseVehicle", 1);
        long closedVersion = version(closedId);
        String finalInvoice = get(closedId).body().get("finalInvoiceId").asString();

        JsonNode signed = signed();
        String signedId = signed.get("id").asString();
        long signedVersion = version(signedId);

        invoiced(closed, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        invoiced(signed, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(get(closedId).body().get("status").asString()).isEqualTo("CLOSED");
            assertThat(version(closedId)).isEqualTo(closedVersion);
            assertThat(get(closedId).body().get("finalInvoiceId").asString()).isEqualTo(finalInvoice);
            assertThat(outboxRows(closedId, "ReleaseVehicle")).isEqualTo(1);
            assertThat(get(signedId).body().get("status").asString()).isEqualTo("SIGNED");
            assertThat(version(signedId)).isEqualTo(signedVersion);
            assertThat(outboxRows(signedId, "ReleaseVehicle")).isZero();
            assertThat(outOf(signedId, "ReleaseVehicle")).isEmpty();
        });
    }

    @Test
    void billingIsDown() {
        JsonNode s = returning(UUID.randomUUID().toString());
        String id = s.get("id").asString();
        long v = version(id);
        assertThat(cancel(id, v).status()).isEqualTo(409);
        assertQuiet(id, "RETURNING", v, "ReleaseVehicle", "ContractCancelled");
    }

    // ---- Billing replies are applied once ----

    @Test
    void sameReplyTwice() {
        JsonNode s = returning(UUID.randomUUID().toString());
        String id = s.get("id").asString();
        String event = UUID.randomUUID().toString();
        String invoiceId = UUID.randomUUID().toString();
        invoiced(s, event, invoiceId);
        invoiced(s, event, invoiceId);
        awaitStatus(id, "CLOSED");
        awaitOut(id, "ReleaseVehicle", 1);
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outOf(id, "ReleaseVehicle")).hasSize(1);
            assertThat(outboxRows(id, "ReleaseVehicle")).isEqualTo(1);
        });
    }

    @Test
    void malformedReply(CapturedOutput log) {
        JsonNode s = returning(UUID.randomUUID().toString());
        String id = s.get("id").asString();
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        List<RecordMetadata> bad = new ArrayList<>();
        bad.add(send(BILLING_EVENTS, id, envelope("Unknown" + marker, UUID.randomUUID().toString(), id,
                ",\"invoiceId\":\"" + UUID.randomUUID() + "\"")));
        bad.add(send(BILLING_EVENTS, id, envelope("FinalInvoiceIssued", UUID.randomUUID().toString(), id,
                ",\"invoiceId\":\"not-a-uuid-" + marker + "\"")));
        bad.add(send(BILLING_EVENTS, id, "{\"type\":\"FinalInvoiceIssued\",\"contractId\":\"" + id + "\",\"invoiceId\":\""
                + UUID.randomUUID() + "\",\"note\":\"" + marker + "\"}"));
        bad.add(send(BILLING_EVENTS, id, "{not json " + marker));
        await().pollDelay(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(status(id)).isEqualTo("RETURNING"));
        invoiced(s, UUID.randomUUID().toString());
        awaitStatus(id, "CLOSED");
        assertThat(log.getAll()).doesNotContain(marker);
        bad.forEach(m -> assertLogsPosition(log.getAll(), m));
    }


    static void assertLogsPosition(String log, RecordMetadata m) {
        java.util.regex.Pattern pos = java.util.regex.Pattern
                .compile(java.util.regex.Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?!\\d)");
        assertThat(log.lines().toList()).as("log line for " + m).anyMatch(l -> pos.matcher(l).find());
    }

    // ---- Contract shows its return ----

    @Test
    void closedContractDetail() {
        String returnId = UUID.randomUUID().toString();
        String invoiceId = UUID.randomUUID().toString();
        JsonNode s = closed(returnId, invoiceId);
        JsonNode before = get(s.get("id").asString()).body();
        assertThat(before.get("status").asString()).isEqualTo("CLOSED");
        assertThat(before.get("returnId").asString()).isEqualTo(returnId);
        assertThat(Instant.parse(before.get("returnedAt").asString())).isNotNull();
        assertThat(Instant.parse(before.get("closedAt").asString())).isNotNull();
        assertThat(before.get("finalInvoiceId").asString()).isEqualTo(invoiceId);
        for (String f : List.of("termMonths", "downPayment", "residualValue", "monthlyPayment", "totalPayments",
                "totalInterest", "startDate", "schedule")) {
            assertThat(before.get(f)).as(f).isEqualTo(s.get(f));
        }
    }

    @Test
    void returningContractHidesTheCloseFields() {
        JsonNode s = signed();
        assertThat(get(s.get("id").asString()).body().has("returnId")).isFalse();
        assertThat(get(s.get("id").asString()).body().has("returnedAt")).isFalse();
        returned(s, UUID.randomUUID().toString());
        awaitStatus(s.get("id").asString(), "RETURNING");
        JsonNode c = get(s.get("id").asString()).body();
        assertThat(c.has("returnId")).isTrue();
        assertThat(c.has("returnedAt")).isTrue();
        assertThat(c.has("closedAt")).isFalse();
        assertThat(c.has("finalInvoiceId")).isFalse();
    }

    @Test
    void billingReadsAReturningContract() {
        String returnId = UUID.randomUUID().toString();
        JsonNode s = returning(returnId);
        String id = s.get("id").asString();
        JsonNode user = get(id).body();
        Resp r = call("GET", "/api/contracts/" + id, null, billing());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("RETURNING");
        assertThat(r.body().get("returnId").asString()).isEqualTo(returnId);
        assertThat(r.body().get("kmPerYear").asInt()).isEqualTo(15000);
        assertThat(r.body().get("startDate").asString()).isEqualTo("2026-12-20");
        assertThat(r.body().get("vehicle").get("id").asString()).isEqualTo(vehicleOf(s));
        assertThat(r.body().get("customerId").asString()).isEqualTo(user.get("customerId").asString());
        assertThat(r.body().get("customerName").asString()).isEqualTo("Olena Koval");
    }

    // ---- Cancel a contract (changed) ----

    @Test
    void returningOrClosedContractCannotBeCancelled() {
        JsonNode r = returning(UUID.randomUUID().toString());
        String returningId = r.get("id").asString();
        long returningVersion = version(returningId);
        JsonNode c = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        String closedId = c.get("id").asString();
        awaitOut(closedId, "ReleaseVehicle", 1);
        long closedVersion = version(closedId);

        assertThat(cancel(returningId, returningVersion).status()).isEqualTo(409);
        assertThat(cancel(closedId, closedVersion).status()).isEqualTo(409);
        assertThat(status(returningId)).isEqualTo("RETURNING");
        assertThat(status(closedId)).isEqualTo("CLOSED");
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outboxRows(returningId, "ReleaseVehicle")).isZero();
            assertThat(outboxRows(returningId, "ContractCancelled")).isZero();
            assertThat(outboxRows(closedId, "ReleaseVehicle")).isEqualTo(1);
            assertThat(outboxRows(closedId, "ContractCancelled")).isZero();
        });
    }

    // ---- Find contracts (changed) ----

    @Test
    void filterByANewStatus() {
        JsonNode s = signed();
        JsonNode c = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        for (String[] row : new String[][] {{"SIGNED", s.get("id").asString(), c.get("id").asString()},
                {"CLOSED", c.get("id").asString(), s.get("id").asString()}}) {
            Resp r = call("GET", "/api/contracts?status=" + row[0] + "&size=100", null, sales());
            assertThat(r.status()).as(r.raw()).isEqualTo(200);
            List<String> ids = r.body().get("items").valueStream().map(n -> n.get("id").asString()).toList();
            assertThat(ids).contains(row[1]).doesNotContain(row[2]);
            assertThat(r.body().get("items").valueStream().map(n -> n.get("status").asString()).distinct().toList())
                    .containsExactly(row[0]);
        }
        assertThat(call("GET", "/api/contracts?status=RETURNING", null, sales()).status()).isEqualTo(200);
    }

    // ---- Duplicate and late replies (changed) ----

    @Test
    void rejectedForASettledContract() {
        JsonNode returning = returning(UUID.randomUUID().toString());
        JsonNode closed = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        for (JsonNode c : List.of(returning, closed)) {
            String id = c.get("id").asString();
            String status = status(id);
            long v = version(id);
            int releases = outboxRows(id, "ReleaseVehicle");
            rejected(c);
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(status(id)).isEqualTo(status);
                assertThat(version(id)).isEqualTo(v);
                assertThat(outboxRows(id, "ReleaseVehicle")).isEqualTo(releases);
            });
        }
    }

    @Test
    void reservedAgainForAReturningOrClosedContract() {
        JsonNode returning = returning(UUID.randomUUID().toString());
        JsonNode closed = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        awaitOut(closed.get("id").asString(), "ReleaseVehicle", 1);
        for (JsonNode c : List.of(returning, closed)) {
            String id = c.get("id").asString();
            String status = status(id);
            long v = version(id);
            int releases = outboxRows(id, "ReleaseVehicle");
            reserved(c);
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(status(id)).isEqualTo(status);
                assertThat(version(id)).isEqualTo(v);
                assertThat(outboxRows(id, "ReleaseVehicle")).isEqualTo(releases);
                assertThat(outOf(id, "ReleaseVehicle")).hasSize(releases);
            });
        }
    }

    @Test
    void malformedMessage(CapturedOutput log) {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        List<RecordMetadata> bad = new ArrayList<>();
        // VehicleReturned without returnId
        bad.add(send(VEHICLE_EVENTS, id, envelope("VehicleReturned", UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleOf(s) + "\",\"note\":\"" + marker + "\"")));
        // VehicleReturned with a non-UUID returnId
        bad.add(send(VEHICLE_EVENTS, id, envelope("VehicleReturned", UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleOf(s) + "\",\"returnId\":\"not-a-uuid-" + marker + "\"")));
        // unknown type
        bad.add(send(VEHICLE_EVENTS, id, envelope("Unknown" + marker, UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleOf(s) + "\"")));
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(status(id)).isEqualTo("SIGNED");
            assertThat(outboxRows(id, "ContractReturned")).isZero();
        });
        returned(s, UUID.randomUUID().toString());
        awaitStatus(id, "RETURNING");
        assertThat(log.getAll()).doesNotContain(marker);
        bad.forEach(m -> assertLogsPosition(log.getAll(), m));
    }

    // ---- Contract events and outbox (changed) ----

    @Test
    void startDateOnTheReserve() {
        JsonNode d = draft("2027-01-01");
        assertThat(sign(d).status()).isEqualTo(202);
        String id = d.get("id").asString();
        awaitOut(id, "ReserveVehicle", 1);
        assertThat(outOf(id, "ReserveVehicle").get(0).json().get("startDate").asString()).isEqualTo("2027-01-01");
    }

    @Test
    void eventFields() throws Exception {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String returnId = UUID.randomUUID().toString();
        returned(s, returnId);
        awaitStatus(id, "RETURNING");
        invoiced(s, UUID.randomUUID().toString());
        awaitStatus(id, "CLOSED");
        awaitOut(id, "ReserveVehicle", 1);
        awaitOut(id, "ReleaseVehicle", 1);
        awaitOut(id, "ContractReturned", 1);
        Map<String, Set<String>> fields = Map.of(
                "ReserveVehicle", Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId", "startDate"),
                "ReleaseVehicle", Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId"),
                "ContractReturned", Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "returnId"));
        for (var e : fields.entrySet()) {
            String type = e.getKey();
            Path example = Path.of("../../docs/events/" + type + ".json");
            assertThat(example).as("catalog example for " + type).exists();
            Set<String> catalog = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
            Msg m = outOf(id, type).get(0);
            assertThat(new HashSet<>(m.json().propertyNames())).as(type).isEqualTo(catalog).isEqualTo(e.getValue());
            assertThat(UUID.fromString(m.json().get("eventId").asString())).isNotNull();
            assertThat(Instant.parse(m.json().get("occurredAt").asString())).isNotNull();
            assertThat(m.raw()).doesNotContain("Olena").doesNotContain("Koval").doesNotContain("24000")
                    .doesNotContain("Volkswagen");
        }
        assertThat(outOf(id, "ContractReturned").get(0).json().get("returnId").asString()).isEqualTo(returnId);
        assertThat(outOf(id, "ContractReturned").get(0).key()).isEqualTo(id);
    }

    @Test
    void returnIsAnnounced() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String returnId = UUID.randomUUID().toString();
        returned(s, returnId);
        awaitOut(id, "ContractReturned", 1);
        assertThat(outOf(id, "ContractReturned").get(0).key()).isEqualTo(id);
        assertThat(outOf(id, "ContractReturned").get(0).json().get("returnId").asString()).isEqualTo(returnId);
    }

    @Test
    void closingPublishesNoContractEvent() {
        JsonNode s = closed(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        String id = s.get("id").asString();
        awaitOut(id, "ReleaseVehicle", 1);
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outOf(id, "ContractReturned")).hasSize(1);
            assertThat(outOf(id, "ContractSigned")).hasSize(1);
            assertThat(outOf(id, "ContractCancelled")).isEmpty();
            assertThat(outboxRows(id, "ContractCancelled")).isZero();
        });
    }

    @Test
    void rollbackLeavesNoEvent() {
        // The ContractReturned outbox insert throws, so the transaction that makes the contract RETURNING rolls back.
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        jdbc.execute("create table test_fail_returned (contract_id text primary key)");
        jdbc.execute("""
                create function test_fail_returned() returns trigger language plpgsql as $$
                begin
                  if new.payload::json->>'type' = 'ContractReturned'
                     and exists (select 1 from test_fail_returned where contract_id = new.message_key) then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger test_fail_returned_trg before insert on outbox "
                + "for each row execute function test_fail_returned()");
        try {
            jdbc.update("insert into test_fail_returned values (?)", id);
            returned(s, UUID.randomUUID().toString());
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(status(id)).isEqualTo("SIGNED");
                assertThat(version(id)).isEqualTo(v);
                assertThat(get(id).body().has("returnId")).isFalse();
                assertThat(outboxRows(id, "ContractReturned")).isZero();
                assertThat(outOf(id, "ContractReturned")).isEmpty();
            });
        } finally {
            jdbc.execute("drop trigger if exists test_fail_returned_trg on outbox");
            jdbc.execute("drop function if exists test_fail_returned()");
            jdbc.execute("drop table if exists test_fail_returned");
        }
        // with the failure gone, a fresh return event goes through: the rollback lost nothing but the one attempt
        returned(s, UUID.randomUUID().toString());
        awaitStatus(id, "RETURNING");
        awaitOut(id, "ContractReturned", 1);
    }
}
