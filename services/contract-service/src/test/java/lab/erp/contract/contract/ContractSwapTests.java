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
import tools.jackson.databind.node.ObjectNode;

/**
 * Scenarios of add-vehicle-swap, specs/contracts: "Vehicle swapped", "A swap for a cancelled contract releases the
 * replacement", "Swap replies are applied once", "Contract shows its swaps" and the changed "Contract events for
 * Billing". Test names map to scenario names. Producer: {@code fleet.vehicle-events} (VehicleSwapped, key =
 * contractId). Consumers: {@code fleet.vehicle-commands} (key = vehicleId) and {@code contract.contract-events} (key
 * = contractId). Clock: Europe/Berlin, today 2026-12-15. Catalog: docs/events/{VehicleSwapped,ContractVehicleSwapped}.json.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class ContractSwapTests {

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

    // ---- swap helpers ----

    static final String V2_VIN = "WVWZZZ1JZXW000123";
    static final String V1_VIN = "WVWZZZ1KZAW000001"; // from the application stub

    /** A valid VehicleSwapped for the contract's current car (swap date 2027-05-10, odometer 7512, new start 300). */
    ObjectNode swapEvent(String contractId, String oldVehicleId, String newVehicleId, String swapId) {
        ObjectNode n = JSON.createObjectNode();
        n.put("eventId", UUID.randomUUID().toString());
        n.put("type", "VehicleSwapped");
        n.put("occurredAt", "2026-12-15T10:00:00Z");
        n.put("tenantId", "acme");
        n.put("contractId", contractId);
        n.put("vehicleId", oldVehicleId);
        n.put("newVehicleId", newVehicleId);
        n.put("swapId", swapId);
        n.put("newVin", V2_VIN);
        n.put("newMake", "Skoda");
        n.put("newModel", "Octavia");
        n.put("swapDate", "2027-05-10");
        n.put("odometerKm", 7512);
        n.put("newStartKm", 300);
        return n;
    }

    RecordMetadata sendSwap(ObjectNode event) {
        return send(VEHICLE_EVENTS, event.get("contractId").asString(), event.toString());
    }

    /** Swaps the contract's current car for a new one and returns the event that was sent. */
    ObjectNode swap(JsonNode c, String currentVehicleId, String newVehicleId, String swapId) {
        ObjectNode e = swapEvent(c.get("id").asString(), currentVehicleId, newVehicleId, swapId);
        sendSwap(e);
        return e;
    }

    void awaitSwaps(String id, int n) {
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(get(id).body().get("swaps")).hasSize(n));
    }

    List<Msg> releasesFor(String vehicleId) {
        return out.stream().filter(m -> m.json() != null && "ReleaseVehicle".equals(m.json().path("type").asString())
                && vehicleId.equals(m.json().path("vehicleId").asString())).toList();
    }

    /** A CANCELLED contract with a pending ReleaseVehicle for the old car; also returns the cancelled snapshot. */
    JsonNode cancelledByUser() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        assertThat(cancel(id, version(id)).status()).isEqualTo(200);
        return s;
    }

    // ---- Vehicle swapped ----

    @Test
    void swapApplied() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        JsonNode before = get(id).body();
        String v1 = vehicleOf(s), v2 = UUID.randomUUID().toString(), swapId = UUID.randomUUID().toString();
        swap(s, v1, v2, swapId);
        awaitSwaps(id, 1);
        JsonNode c = get(id).body();
        assertThat(c.get("status").asString()).isEqualTo("SIGNED");
        assertThat(c.get("vehicle").get("id").asString()).isEqualTo(v2);
        assertThat(c.get("vehicle").get("vin").asString()).isEqualTo(V2_VIN);
        assertThat(c.get("vehicle").get("make").asString()).isEqualTo("Skoda");
        assertThat(c.get("vehicle").get("model").asString()).isEqualTo("Octavia");
        assertThat(c.get("vehicle").get("listPrice")).isEqualTo(before.get("vehicle").get("listPrice"));
        for (String f : List.of("termMonths", "downPayment", "residualValue", "monthlyPayment", "totalPayments",
                "totalInterest", "startDate", "schedule", "kmPerYear")) {
            assertThat(c.get(f)).as(f).isEqualTo(before.get(f));
        }
        assertThat(c.get("version").asLong()).isEqualTo(before.get("version").asLong() + 1);
        JsonNode e = c.get("swaps").get(0);
        assertThat(e.get("swapId").asString()).isEqualTo(swapId);
        assertThat(e.get("swapDate").asString()).isEqualTo("2027-05-10");
        assertThat(e.get("oldVehicle").get("id").asString()).isEqualTo(v1);
        assertThat(e.get("oldVehicle").get("vin").asString()).isEqualTo(V1_VIN);
        assertThat(e.get("newVehicle").get("id").asString()).isEqualTo(v2);
        assertThat(e.get("newVehicle").get("vin").asString()).isEqualTo(V2_VIN);
        assertThat(e.get("odometerKm").asInt()).isEqualTo(7512);
        assertThat(e.get("newStartKm").asInt()).isEqualTo(300);
        awaitOut(id, "ContractVehicleSwapped", 1);
        assertThat(outboxRows(id, "ContractVehicleSwapped")).isEqualTo(1);
    }

    @Test
    void staleWriteAfterASwap() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long stale = version(id);
        swap(s, vehicleOf(s), UUID.randomUUID().toString(), UUID.randomUUID().toString());
        awaitSwaps(id, 1);
        assertThat(cancel(id, stale).status()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("SIGNED");
    }

    @Test
    void twoSwaps() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String v2 = UUID.randomUUID().toString(), v3 = UUID.randomUUID().toString();
        String swap1 = UUID.randomUUID().toString(), swap2 = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), v2, swap1);
        awaitSwaps(id, 1);
        swap(s, v2, v3, swap2);
        awaitSwaps(id, 2);
        JsonNode c = get(id).body();
        assertThat(c.get("vehicle").get("id").asString()).isEqualTo(v3);
        assertThat(c.get("swaps").get(0).get("swapId").asString()).isEqualTo(swap1);
        assertThat(c.get("swaps").get(1).get("swapId").asString()).isEqualTo(swap2);
        assertThat(c.get("swaps").get(1).get("oldVehicle").get("id").asString()).isEqualTo(v2);
        assertThat(c.get("swaps").get(1).get("newVehicle").get("id").asString()).isEqualTo(v3);
    }

    @Test
    void returnAfterASwap() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String v2 = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), v2, UUID.randomUUID().toString());
        returned(s, UUID.randomUUID().toString(), UUID.randomUUID().toString(), v2);
        awaitStatus(id, "RETURNING");
        assertThat(get(id).body().get("vehicle").get("id").asString()).isEqualTo(v2);
        awaitOut(id, "ContractVehicleSwapped", 1);
        awaitOut(id, "ContractReturned", 1);
        List<String> order = jdbc.queryForList(
                "select payload::json->>'type' from outbox where payload::json->>'contractId' = ?"
                        + " and payload::json->>'type' in ('ContractVehicleSwapped','ContractReturned') order by seq",
                String.class, id);
        assertThat(order).containsExactly("ContractVehicleSwapped", "ContractReturned");
    }

    // ---- A swap for a cancelled contract releases the replacement ----

    @Test
    void cancelledBeforeTheSwapArrived() {
        for (int i = 0; i < 2; i++) {
            JsonNode s;
            if (i == 0) {
                s = cancelledByUser();
            } else { // cancelled by system after a rejected reservation
                s = signing();
                rejected(s);
                awaitStatus(s.get("id").asString(), "CANCELLED");
            }
            String id = s.get("id").asString();
            JsonNode before = get(id).body();
            String v2 = UUID.randomUUID().toString();
            swap(s, vehicleOf(s), v2, UUID.randomUUID().toString());
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(releasesFor(v2)).hasSize(1));
            Msg m = releasesFor(v2).get(0);
            assertThat(m.key()).isEqualTo(v2);
            assertThat(m.json().get("contractId").asString()).isEqualTo(id);
            assertThat(m.json().get("vehicleId").asString()).isEqualTo(v2);
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                JsonNode c = get(id).body();
                assertThat(c.get("status").asString()).isEqualTo("CANCELLED");
                assertThat(c.get("version")).isEqualTo(before.get("version"));
                assertThat(c.get("vehicle")).isEqualTo(before.get("vehicle"));
                assertThat(c.get("swaps")).isEmpty();
                assertThat(outboxRows(id, "ContractVehicleSwapped")).isZero();
                assertThat(outOf(id, "ContractVehicleSwapped")).isEmpty();
                assertThat(releasesFor(v2)).hasSize(1);
            });
        }
    }

    @Test
    void swapOfAnotherVehicle(CapturedOutput log) {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        String v2 = UUID.randomUUID().toString();
        ObjectNode e = swapEvent(id, UUID.randomUUID().toString(), v2, UUID.randomUUID().toString());
        e.put("newModel", marker);
        RecordMetadata m = sendSwap(e);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(errorLines(log, m)).hasSize(1));
        String line = errorLines(log, m).get(0);
        assertThat(line).contains(id).doesNotContain(marker).doesNotContain(V2_VIN);
        assertThat(log.getAll()).doesNotContain(marker);
        assertQuiet(id, "SIGNED", v, "ContractVehicleSwapped");
        assertThat(get(id).body().get("swaps")).isEmpty();
        assertThat(get(id).body().get("vehicle").get("id").asString()).isEqualTo(vehicleOf(s));
        assertThat(releasesFor(v2)).isEmpty();
    }

    @Test
    void swapOfAnUnknownOrUnsettledContract(CapturedOutput log) {
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        // unknown contract
        String unknown = UUID.randomUUID().toString();
        ObjectNode e1 = swapEvent(unknown, UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                UUID.randomUUID().toString());
        e1.put("newModel", marker);
        RecordMetadata m1 = sendSwap(e1);
        // a SIGNING contract (neither SIGNED nor CANCELLED)
        JsonNode s = signing();
        String id = s.get("id").asString();
        String v2 = UUID.randomUUID().toString();
        ObjectNode e2 = swapEvent(id, vehicleOf(s), v2, UUID.randomUUID().toString());
        e2.put("newModel", marker);
        RecordMetadata m2 = sendSwap(e2);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(errorLines(log, m1)).hasSize(1);
            assertThat(errorLines(log, m2)).hasSize(1);
        });
        assertThat(log.getAll()).doesNotContain(marker);
        assertThat(outOf(unknown, "ContractVehicleSwapped")).isEmpty();
        assertThat(releasesFor(e1.get("newVehicleId").asString())).isEmpty();
        assertQuiet(id, "SIGNING", version(id), "ContractVehicleSwapped");
        assertThat(releasesFor(v2)).isEmpty();
    }

    /** ERROR lines that carry the record's topic, partition and offset. */
    static List<String> errorLines(CapturedOutput log, RecordMetadata m) {
        java.util.regex.Pattern pos = java.util.regex.Pattern
                .compile(java.util.regex.Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?!\\d)");
        return log.getAll().lines().filter(l -> l.contains("ERROR") && pos.matcher(l).find())
                .toList();
    }

    // ---- Swap replies are applied once ----

    @Test
    void sameEventTwice() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        ObjectNode e = swapEvent(id, vehicleOf(s), UUID.randomUUID().toString(), UUID.randomUUID().toString());
        sendSwap(e);
        sendSwap(e);
        awaitSwaps(id, 1);
        awaitOut(id, "ContractVehicleSwapped", 1);
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(get(id).body().get("swaps")).hasSize(1);
            assertThat(outOf(id, "ContractVehicleSwapped")).hasSize(1);
            assertThat(outboxRows(id, "ContractVehicleSwapped")).isEqualTo(1);
        });
    }

    @Test
    void sameSwapNewEventId() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String v2 = UUID.randomUUID().toString(), swapId = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), v2, swapId);
        awaitSwaps(id, 1);
        long v = version(id);
        swap(s, vehicleOf(s), v2, swapId); // new eventId, same swapId
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(version(id)).isEqualTo(v);
            assertThat(get(id).body().get("swaps")).hasSize(1);
            assertThat(outOf(id, "ContractVehicleSwapped")).hasSize(1);
            assertThat(outboxRows(id, "ContractVehicleSwapped")).isEqualTo(1);
        });
    }

    @Test
    void malformedSwap(CapturedOutput log) {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        String cur = vehicleOf(s);
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        List<RecordMetadata> bad = new ArrayList<>();
        List<java.util.function.Consumer<ObjectNode>> breakers = List.of(
                e -> e.remove("newVehicleId"),
                e -> e.put("newVehicleId", "not-a-uuid"),
                e -> e.remove("swapId"),
                e -> e.put("swapId", "not-a-uuid"),
                e -> e.put("newVin", "ABC"),
                e -> e.put("newVin", "WVWZZZ1JZXW00012O"), // letter O is not a VIN character
                e -> e.put("newVin", "WVWZZZ1JZXW0001234"),
                e -> e.remove("newVin"),
                e -> e.put("newMake", "  "),
                e -> e.put("newMake", "Sko\u0000da"),
                e -> e.put("newMake", "Sko\nda"),
                e -> e.put("newModel", "Octa\u0000via"),
                e -> e.put("newModel", "Octa\nvia"),
                e -> e.put("newMake", "M".repeat(61)),
                e -> e.put("newModel", ""),
                e -> e.put("newModel", marker + "x".repeat(20)),
                e -> e.put("swapDate", "10.05.2027"),
                e -> e.put("swapDate", "1969-12-31"),
                e -> e.put("swapDate", "2201-01-01"),
                e -> e.remove("swapDate"),
                e -> e.put("odometerKm", -1),
                e -> e.put("odometerKm", 2000001),
                e -> e.put("odometerKm", 7512.5),
                e -> e.put("odometerKm", "abc"),
                e -> e.remove("odometerKm"),
                e -> e.put("newStartKm", -1),
                e -> e.put("newStartKm", 2000001),
                e -> e.put("newStartKm", 300.5),
                e -> e.put("newStartKm", "abc"),
                e -> e.put("odometerKm", "300"),
                e -> e.put("newStartKm", "300"),
                e -> e.remove("newStartKm"));
        for (var breaker : breakers) {
            ObjectNode e = swapEvent(id, cur, UUID.randomUUID().toString(), UUID.randomUUID().toString());
            e.put("newModel", marker);
            breaker.accept(e);
            bad.add(sendSwap(e));
        }
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(version(id)).isEqualTo(v);
            assertThat(get(id).body().get("swaps")).isEmpty();
            assertThat(outboxRows(id, "ContractVehicleSwapped")).isZero();
        });
        String v2 = UUID.randomUUID().toString();
        swap(s, cur, v2, UUID.randomUUID().toString());
        awaitSwaps(id, 1);
        assertThat(get(id).body().get("vehicle").get("id").asString()).isEqualTo(v2);
        assertThat(log.getAll()).doesNotContain(marker);
        bad.forEach(m -> assertLogsPosition(log.getAll(), m));
        awaitOut(id, "ContractVehicleSwapped", 1);
        // D7: year 1970 to 2200 is inclusive, so the last day of 2200 is accepted
        ObjectNode last = swapEvent(id, v2, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        last.put("swapDate", "2200-12-31");
        sendSwap(last);
        awaitSwaps(id, 2);
        assertThat(get(id).body().get("swaps").get(1).get("swapDate").asString()).isEqualTo("2200-12-31");
    }

    static void assertLogsPosition(String log, RecordMetadata m) {
        java.util.regex.Pattern pos = java.util.regex.Pattern
                .compile(java.util.regex.Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?!\\d)");
        assertThat(log.lines().toList()).as("log line for " + m).anyMatch(l -> pos.matcher(l).find());
    }

    // ---- Contract shows its swaps ----

    @Test
    void detailAfterASwap() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        assertThat(get(id).body().get("swaps")).isEmpty(); // no swaps: an empty list, not absent
        String v2 = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), v2, UUID.randomUUID().toString());
        awaitSwaps(id, 1);
        JsonNode e = get(id).body().get("swaps").get(0);
        assertThat(e.get("swapDate").asString()).isEqualTo("2027-05-10");
        assertThat(e.get("oldVehicle").get("vin").asString()).isEqualTo(V1_VIN);
        assertThat(e.get("newVehicle").get("vin").asString()).isEqualTo(V2_VIN);
        assertThat(e.get("odometerKm").asInt()).isEqualTo(7512);
        assertThat(e.get("newStartKm").asInt()).isEqualTo(300);
    }

    @Test
    void listDoesNotIncludeSwaps() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        swap(s, vehicleOf(s), UUID.randomUUID().toString(), UUID.randomUUID().toString());
        awaitSwaps(id, 1);
        Resp r = call("GET", "/api/contracts?size=100", null, sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        JsonNode item = r.body().get("items").valueStream().filter(n -> id.equals(n.get("id").asString()))
                .findFirst().orElseThrow();
        assertThat(item.has("swaps")).isFalse();
    }

    @Test
    void billingSeesTheSwaps() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String v2 = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), v2, UUID.randomUUID().toString());
        awaitSwaps(id, 1);
        returned(s, UUID.randomUUID().toString(), UUID.randomUUID().toString(), v2);
        awaitStatus(id, "RETURNING");
        Resp r = call("GET", "/api/contracts/" + id, null, billing());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("swaps")).hasSize(1);
        assertThat(r.body().get("swaps").get(0).get("newVehicle").get("id").asString()).isEqualTo(v2);
        assertThat(r.body().get("swaps").get(0).get("odometerKm").asInt()).isEqualTo(7512);
    }

    // ---- Contract events for Billing (changed) ----

    @Test
    void swapIsAnnounced() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        String swapId = UUID.randomUUID().toString();
        swap(s, vehicleOf(s), UUID.randomUUID().toString(), swapId);
        awaitOut(id, "ContractVehicleSwapped", 1);
        Msg m = outOf(id, "ContractVehicleSwapped").get(0);
        assertThat(m.key()).isEqualTo(id);
        assertThat(m.json().get("swapId").asString()).isEqualTo(swapId);
    }

    @Test
    void eventFields() throws Exception {
        JsonNode s = signed();
        String id = s.get("id").asString();
        swap(s, vehicleOf(s), UUID.randomUUID().toString(), UUID.randomUUID().toString());
        awaitOut(id, "ContractVehicleSwapped", 1);
        Path example = Path.of("../../docs/events/ContractVehicleSwapped.json");
        assertThat(example).as("catalog example").exists();
        Set<String> catalog = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
        Msg m = outOf(id, "ContractVehicleSwapped").get(0);
        assertThat(new HashSet<>(m.json().propertyNames())).isEqualTo(catalog)
                .isEqualTo(Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "swapId"));
        assertThat(UUID.fromString(m.json().get("eventId").asString())).isNotNull();
        assertThat(Instant.parse(m.json().get("occurredAt").asString())).isNotNull();
        // random UUIDs contain digit runs like "300" by chance, so look at the text without them
        assertThat(m.raw().replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "")).doesNotContain("Olena").doesNotContain("Koval").doesNotContain("24000")
                .doesNotContain("Volkswagen").doesNotContain("Skoda").doesNotContain(V2_VIN).doesNotContain(V1_VIN)
                .doesNotContain("7512").doesNotContain("300");
    }

    @Test
    void rollbackLeavesNoEvent() {
        // The ContractVehicleSwapped outbox insert throws, so the transaction that applies the swap rolls back.
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        String cur = vehicleOf(s);
        jdbc.execute("create table test_fail_swapped (contract_id text primary key)");
        jdbc.execute("""
                create function test_fail_swapped() returns trigger language plpgsql as $$
                begin
                  if new.payload::json->>'type' = 'ContractVehicleSwapped'
                     and exists (select 1 from test_fail_swapped where contract_id = new.message_key) then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger test_fail_swapped_trg before insert on outbox "
                + "for each row execute function test_fail_swapped()");
        String v2 = UUID.randomUUID().toString(), swapId = UUID.randomUUID().toString();
        try {
            jdbc.update("insert into test_fail_swapped values (?)", id);
            swap(s, cur, v2, swapId);
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                JsonNode c = get(id).body();
                assertThat(c.get("vehicle").get("id").asString()).isEqualTo(cur);
                assertThat(c.get("version").asLong()).isEqualTo(v);
                assertThat(c.get("swaps")).isEmpty();
                assertThat(outboxRows(id, "ContractVehicleSwapped")).isZero();
                assertThat(outOf(id, "ContractVehicleSwapped")).isEmpty();
            });
        } finally {
            jdbc.execute("drop trigger if exists test_fail_swapped_trg on outbox");
            jdbc.execute("drop function if exists test_fail_swapped()");
            jdbc.execute("drop table if exists test_fail_swapped");
        }
        // with the failure gone, the swap goes through: the rollback lost nothing but the one attempt
        swap(s, cur, v2, swapId);
        awaitSwaps(id, 1);
        awaitOut(id, "ContractVehicleSwapped", 1);
        assertThat(get(id).body().get("vehicle").get("id").asString()).isEqualTo(v2);
    }
}
