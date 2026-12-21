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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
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
 * Scenarios of add-vehicle-buyout: specs/vehicle-buyout and the contracts / observability deltas. Test names map to
 * scenario names. Producers: {@code fleet.vehicle-events} (VehicleSold, VehicleSaleRejected, VehicleReturned,
 * VehicleSwapped; key = contractId) and {@code billing.billing-events} (FinalInvoiceIssued). Consumers:
 * {@code fleet.vehicle-commands} (SellVehicle; key = vehicleId) and {@code contract.contract-events}
 * (ContractBoughtOut; key = contractId). Clock: Europe/Berlin. Worked example: start 2027-01-01, 48 months, window
 * start 2030-12-01. Catalog: docs/events/{SellVehicle,ContractBoughtOut}.json.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class ContractBuyoutTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String CONTRACT_EVENTS = "contract.contract-events";
    static final String VEHICLE_EVENTS = "fleet.vehicle-events";
    static final String BILLING_EVENTS = "billing.billing-events";
    static final String WINDOW = "2030-12-01";

    record Resp(int status, String contentType, String raw, JsonNode body) {}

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

    static String approvedApp(String customerId, int term) {
        CUSTOMERS.put(customerId, """
                {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                 "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(customerId));
        String id = UUID.randomUUID().toString();
        APPS.put(id, """
                {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                 "model":"Golf","listPrice":"24000.00"},"termMonths":%d,"downPayment":"4800.00","status":"APPROVED",
                 "version":1,"monthlyIncome":"4000.00","reasons":[],"score":700}"""
                .formatted(id, customerId, UUID.randomUUID(), term));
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
            return new Resp(res.getStatusCode().value(), String.valueOf(res.getHeaders().getContentType()), text, node);
        });
    }

    static String sales() { return TestJwt.token("sales", "sales"); }

    static String billing() { return TestJwt.token("service-account-erp-billing", "billing-service"); }

    Resp get(String id) { return call("GET", "/api/contracts/" + id, null, sales()); }

    Resp cancel(String id, long version) {
        return call("POST", "/api/contracts/" + id + "/cancel",
                "{\"version\":%d,\"reason\":\"Customer changed the car\"}".formatted(version), sales());
    }

    Resp buyout(String id, long version) { return buyoutAs(sales(), id, version); }

    Resp buyoutAs(String token, String id, long version) {
        return call("POST", "/api/contracts/" + id + "/buyout", "{\"version\":" + version + "}", token);
    }

    JsonNode draft(String startDate, int term) {
        String app = approvedApp(UUID.randomUUID().toString(), term);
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

    Resp sign(JsonNode d) {
        return call("POST", "/api/contracts/" + d.get("id").asString() + "/sign",
                "{\"version\":" + d.get("version").asLong() + "}", sales());
    }

    JsonNode signing(String startDate, int term) {
        SettableClockConfig.CLOCK.setDate("2026-12-15"); // signing needs a start date in the future
        JsonNode d = draft(startDate, term);
        Resp r = sign(d);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        return r.body();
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

    void returned(JsonNode c, String returnId, String vehicleId) {
        String id = c.get("id").asString();
        send(VEHICLE_EVENTS, id, envelope("VehicleReturned", UUID.randomUUID().toString(), id,
                ",\"vehicleId\":\"" + vehicleId + "\",\"returnId\":\"" + returnId + "\""));
    }

    void invoiced(JsonNode c, String eventId, String invoiceId) {
        String id = c.get("id").asString();
        send(BILLING_EVENTS, id, envelope("FinalInvoiceIssued", eventId, id, ",\"invoiceId\":\"" + invoiceId + "\""));
    }

    void invoiced(JsonNode c, String invoiceId) { invoiced(c, UUID.randomUUID().toString(), invoiceId); }

    ObjectNode soldEvent(String contractId, String vehicleId) {
        ObjectNode n = JSON.createObjectNode();
        n.put("eventId", UUID.randomUUID().toString());
        n.put("type", "VehicleSold");
        n.put("occurredAt", "2026-12-15T10:00:00Z");
        n.put("tenantId", "acme");
        n.put("contractId", contractId);
        n.put("vehicleId", vehicleId);
        return n;
    }

    ObjectNode rejectedEvent(String contractId, String vehicleId, String reason) {
        ObjectNode n = soldEvent(contractId, vehicleId);
        n.put("type", "VehicleSaleRejected");
        n.put("reason", reason);
        return n;
    }

    RecordMetadata sendEvent(ObjectNode e) { return sendEvent(e.get("contractId").asString(), e); }

    RecordMetadata sendEvent(String key, ObjectNode e) { return send(VEHICLE_EVENTS, key, e.toString()); }

    void sold(JsonNode c) { sendEvent(soldEvent(c.get("id").asString(), vehicleOf(c))); }

    void saleRejected(JsonNode c, String reason) {
        sendEvent(rejectedEvent(c.get("id").asString(), vehicleOf(c), reason));
    }

    void awaitStatus(String id, String expected) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(status(id)).isEqualTo(expected));
    }

    /** A SIGNED contract (signed at 2026-12-15). */
    JsonNode signed(String startDate, int term) {
        JsonNode s = signing(startDate, term);
        reserved(s);
        awaitStatus(s.get("id").asString(), "SIGNED");
        return s;
    }

    /** The worked example: SIGNED, start 2027-01-01, 48 months, window start 2030-12-01. */
    JsonNode signed() { return signed("2027-01-01", 48); }

    /** A BUYING_OUT worked-example contract, requested on {@code date}; the clock stays on that date. */
    JsonNode buyingOut(String date) {
        JsonNode s = signed();
        String id = s.get("id").asString();
        SettableClockConfig.CLOCK.setDate(date);
        Resp r = buyout(id, version(id));
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        return s;
    }

    JsonNode buyingOut() { return buyingOut(WINDOW); }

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

    /** Status, version, and the outbox rows and published messages of the given types stay as given (none). */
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

    static boolean has(JsonNode n, String field) { return n.hasNonNull(field); }

    static void assertLogsPosition(String log, RecordMetadata m) {
        Pattern pos = Pattern.compile(Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?!\\d)");
        assertThat(log.lines().toList()).as("log line for " + m).anyMatch(l -> pos.matcher(l).find());
    }

    // ---- Request a buyout ----

    @Test
    void firstDayOfTheWindow() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate(WINDOW);
        Resp r = buyout(id, v);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        assertThat(r.body().get("status").asString()).isEqualTo("BUYING_OUT");
        assertThat(r.body().get("buyout").get("date").asString()).isEqualTo(WINDOW);
        assertThat(r.body().get("buyout").get("requestedBy").asString()).isEqualTo("sales");
        assertThat(Instant.parse(r.body().get("buyout").get("requestedAt").asString())).isNotNull();
        assertThat(r.body().get("version").asLong()).isEqualTo(v + 1);
        assertThat(get(id).body().get("status").asString()).isEqualTo("BUYING_OUT");
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(outOf(id, "SellVehicle")).hasSize(1));
        Msg m = outOf(id, "SellVehicle").get(0);
        assertThat(m.key()).isEqualTo(vehicleOf(s));
        assertThat(m.json().get("vehicleId").asString()).isEqualTo(vehicleOf(s));
        assertThat(m.json().get("buyoutDate").asString()).isEqualTo(WINDOW);
        assertThat(outboxRows(id, "SellVehicle")).isEqualTo(1);
    }

    // ---- Buyout window ----

    @Test
    void oneDayBeforeTheWindow() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate("2030-11-30");
        assertThat(buyout(id, v).status()).isEqualTo(409);
        assertQuiet(id, "SIGNED", v, "SellVehicle");
    }

    @Test
    void berlinDateDecides() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        SettableClockConfig.CLOCK.setInstant(Instant.parse("2030-11-30T23:30:00Z"));
        Resp r = buyout(id, version(id));
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        assertThat(r.body().get("buyout").get("date").asString()).isEqualTo(WINDOW);
    }

    @Test
    void windowStartOnAShortMonth() {
        JsonNode s = signed("2027-03-31", 12);
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate("2028-02-28");
        assertThat(buyout(id, v).status()).isEqualTo(409);
        assertQuiet(id, "SIGNED", v, "SellVehicle");
        SettableClockConfig.CLOCK.setDate("2028-02-29");
        Resp r = buyout(id, v);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        assertThat(r.body().get("buyout").get("date").asString()).isEqualTo("2028-02-29");
    }

    @Test
    void afterTheContractEnd() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        SettableClockConfig.CLOCK.setDate("2031-01-11");
        Resp r = buyout(id, version(id));
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        assertThat(r.body().get("buyout").get("date").asString()).isEqualTo("2031-01-11");
    }

    // ---- Buyout request checks ----

    @Test
    void contractNotSigned() {
        JsonNode draft = draft("2027-01-01", 48);
        JsonNode signing = signing("2027-01-01", 48);
        JsonNode returning = signed();
        returned(returning, UUID.randomUUID().toString(), vehicleOf(returning));
        awaitStatus(returning.get("id").asString(), "RETURNING");
        JsonNode closed = signed();
        returned(closed, UUID.randomUUID().toString(), vehicleOf(closed));
        awaitStatus(closed.get("id").asString(), "RETURNING");
        invoiced(closed, UUID.randomUUID().toString());
        awaitStatus(closed.get("id").asString(), "CLOSED");
        JsonNode cancelled = signed();
        assertThat(cancel(cancelled.get("id").asString(), version(cancelled.get("id").asString())).status())
                .isEqualTo(200);
        JsonNode buying = buyingOut("2031-01-11"); // clock now inside the window for all of them
        awaitOut(buying.get("id").asString(), "SellVehicle", 1);

        for (JsonNode c : List.of(draft, signing, buying, returning, closed, cancelled)) {
            String id = c.get("id").asString();
            long v = version(id);
            String st = status(id);
            int sells = outboxRows(id, "SellVehicle");
            assertThat(buyout(id, v).status()).as(st).isEqualTo(409);
            assertThat(status(id)).isEqualTo(st);
            assertThat(version(id)).isEqualTo(v);
            assertThat(outboxRows(id, "SellVehicle")).as(st).isEqualTo(sells);
        }
        assertThat(outboxRows(buying.get("id").asString(), "SellVehicle")).isEqualTo(1);
    }

    @Test
    void staleVersionAndParallelRequests() throws Exception {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate(WINDOW);
        assertThat(buyout(id, v - 1).status()).isEqualTo(409);
        assertQuiet(id, "SIGNED", v, "SellVehicle");

        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> { start.await(); return buyout(id, v).status(); });
            var b = pool.submit(() -> { start.await(); return buyout(id, v).status(); });
            start.countDown();
            assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(202, 409);
        } finally {
            pool.shutdownNow();
        }
        awaitOut(id, "SellVehicle", 1);
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outOf(id, "SellVehicle")).hasSize(1);
            assertThat(outboxRows(id, "SellVehicle")).isEqualTo(1);
        });
    }

    @Test
    void unknownContractAndBadBody() {
        SettableClockConfig.CLOCK.setDate(WINDOW);
        Resp unknown = buyout(UUID.randomUUID().toString(), 1);
        assertThat(unknown.status()).isEqualTo(404);
        JsonNode s = signed();
        String id = s.get("id").asString();
        SettableClockConfig.CLOCK.setDate(WINDOW);
        Resp bad = call("POST", "/api/contracts/" + id + "/buyout", "{}", sales());
        assertThat(bad.status()).as(bad.raw()).isEqualTo(422);
        assertThat(bad.contentType()).contains("problem+json");
        // 422 comes before 404
        assertThat(call("POST", "/api/contracts/" + UUID.randomUUID() + "/buyout", "{}", sales()).status()).isEqualTo(422);
        assertThat(unknown.contentType()).contains("problem+json");
        assertQuiet(id, "SIGNED", version(id), "SellVehicle");
    }

    @Test
    void roles() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate(WINDOW);
        String unknown = UUID.randomUUID().toString();
        assertThat(buyoutAs(TestJwt.token("credit", "credit-officer"), unknown, 1).status()).isEqualTo(403);
        assertThat(buyoutAs(TestJwt.token("acc", "accountant"), id, v).status()).isEqualTo(403);
        assertThat(buyoutAs(TestJwt.token("fleet", "fleet"), id, v).status()).isEqualTo(403);
        assertThat(buyoutAs(TestJwt.token("credit", "credit-officer"), id, v).status()).isEqualTo(403);
        assertThat(buyoutAs(billing(), id, v).status()).isEqualTo(403);
        assertThat(buyoutAs(null, unknown, 1).status()).isEqualTo(401);
        assertThat(buyoutAs(TestJwt.expired("sales", "sales"), id, v).status()).isEqualTo(401);
        assertQuiet(id, "SIGNED", v, "SellVehicle");
    }

    @Test
    void onlySalesAndAdminBuyOut() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate(WINDOW);
        for (String[] u : new String[][] {{"acc", "accountant"}, {"credit", "credit-officer"}, {"fleet", "fleet"}}) {
            assertThat(buyoutAs(TestJwt.token(u[0], u[1]), id, v).status()).as(u[1]).isEqualTo(403);
        }
        Resp r = buyoutAs(TestJwt.token("root", "admin"), id, v);
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        assertThat(r.body().get("buyout").get("requestedBy").asString()).isEqualTo("root");
    }

    // ---- A buying-out contract cannot be cancelled ----

    @Test
    void cancelWhileBuyingOut() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        awaitOut(id, "SellVehicle", 1);
        assertThat(cancel(id, v).status()).isEqualTo(409);
        assertQuiet(id, "BUYING_OUT", v, "ContractCancelled", "ReleaseVehicle");
    }

    // ---- Buyout outcome ----

    @Test
    void soldAndClosed() {
        JsonNode s = buyingOut("2030-12-10");
        String id = s.get("id").asString();
        sold(s);
        awaitOut(id, "ContractBoughtOut", 1);
        assertThat(outOf(id, "ContractBoughtOut").get(0).key()).isEqualTo(id);
        assertThat(status(id)).isEqualTo("BUYING_OUT"); // waits for the closing invoice
        String invoice = UUID.randomUUID().toString();
        invoiced(s, invoice);
        awaitStatus(id, "CLOSED");
        JsonNode c = get(id).body();
        assertThat(c.get("finalInvoiceId").asString()).isEqualTo(invoice);
        assertThat(Instant.parse(c.get("closedAt").asString())).isNotNull();
        assertThat(c.get("buyout").get("date").asString()).isEqualTo("2030-12-10");
        assertQuiet(id, "CLOSED", c.get("version").asLong(), "ReleaseVehicle");
        assertThat(outOf(id, "ContractBoughtOut")).hasSize(1);
    }

    @Test
    void saleRejected() {
        for (String reason : List.of("NOT_HELD", "NOT_FOUND")) {
            JsonNode s = buyingOut();
            String id = s.get("id").asString();
            awaitOut(id, "SellVehicle", 1);
            long v = version(id);
            saleRejected(s, reason);
            awaitStatus(id, "SIGNED");
            JsonNode c = get(id).body();
            assertThat(has(c, "buyout")).as(reason).isFalse();
            assertThat(c.get("version").asLong()).isEqualTo(v + 1);
            assertQuiet(id, "SIGNED", v + 1, "ContractBoughtOut", "ContractReturned", "ContractCancelled");
        }
    }

    @Test
    void lateAnswers() {
        JsonNode signed = signed();
        String sid = signed.get("id").asString();
        long sv = version(sid);
        sold(signed);
        assertQuiet(sid, "SIGNED", sv, "ContractBoughtOut");

        JsonNode b = buyingOut();
        String bid = b.get("id").asString();
        sold(b);
        invoiced(b, UUID.randomUUID().toString());
        awaitStatus(bid, "CLOSED");
        long cv = version(bid);
        saleRejected(b, "NOT_HELD");
        assertQuiet(bid, "CLOSED", cv);
        assertThat(get(bid).body().get("buyout").get("date").asString()).isEqualTo(WINDOW);
        assertThat(outOf(bid, "ContractBoughtOut")).hasSize(1);
    }

    @Test
    void answersForAnotherVehicleChangeNothing() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        sendEvent(soldEvent(id, UUID.randomUUID().toString()));
        sendEvent(rejectedEvent(id, UUID.randomUUID().toString(), "NOT_HELD"));
        assertQuiet(id, "BUYING_OUT", v, "ContractBoughtOut");
        assertThat(has(get(id).body(), "buyout")).isTrue();
    }

    @Test
    void answersAppliedOnce() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        ObjectNode e = soldEvent(id, vehicleOf(s));
        sendEvent(e);
        sendEvent(e);
        awaitOut(id, "ContractBoughtOut", 1);
        invoiced(s, UUID.randomUUID().toString());
        awaitStatus(id, "CLOSED");
        sold(s); // new eventId, now CLOSED
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(outOf(id, "ContractBoughtOut")).hasSize(1);
            assertThat(outboxRows(id, "ContractBoughtOut")).isEqualTo(1);
            assertThat(status(id)).isEqualTo("CLOSED");
        });
    }

    @Test
    void fleetIsDown() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        assertQuiet(id, "BUYING_OUT", v, "ContractBoughtOut");
        assertThat(cancel(id, v).status()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("BUYING_OUT");
    }

    // ---- A return or a swap that wins against a buyout ----

    @Test
    void buyingOutContractIsReturned() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        String returnId = UUID.randomUUID().toString();
        returned(s, returnId, vehicleOf(s));
        awaitStatus(id, "RETURNING");
        JsonNode c = get(id).body();
        assertThat(has(c, "buyout")).isFalse();
        assertThat(c.get("returnId").asString()).isEqualTo(returnId);
        assertThat(c.get("version").asLong()).isEqualTo(v + 1);
        awaitOut(id, "ContractReturned", 1);
        assertThat(outOf(id, "ContractReturned").get(0).json().get("returnId").asString()).isEqualTo(returnId);
        assertThat(outOf(id, "ContractReturned")).hasSize(1);
    }

    @Test
    void returnRecordedFirst() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        returned(s, UUID.randomUUID().toString(), vehicleOf(s));
        awaitStatus(id, "RETURNING");
        long v = version(id);
        saleRejected(s, "RETURNED");
        assertQuiet(id, "RETURNING", v, "ContractBoughtOut");
        JsonNode c = get(id).body();
        assertThat(has(c, "buyout")).isFalse();
        assertThat(outOf(id, "ContractReturned")).hasSize(1);
    }

    @Test
    void swapRecordedFirst() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        String v1 = vehicleOf(s), v2 = UUID.randomUUID().toString();
        sendEvent(swapEvent(id, v1, v2));
        awaitStatus(id, "SIGNED");
        JsonNode c = get(id).body();
        assertThat(c.get("vehicle").get("id").asString()).isEqualTo(v2);
        assertThat(has(c, "buyout")).isFalse();
        assertThat(c.get("version").asLong()).isEqualTo(v + 1);
        awaitOut(id, "ContractVehicleSwapped", 1);
        sendEvent(rejectedEvent(id, v1, "NOT_HELD")); // the late answer for the old car
        assertQuiet(id, "SIGNED", v + 1, "ContractBoughtOut");
        assertThat(get(id).body().get("vehicle").get("id").asString()).isEqualTo(v2);
        assertThat(outOf(id, "ContractVehicleSwapped")).hasSize(1);
    }

    @Test
    void secondBuyoutBeforeTheLateRejection() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        String v1 = vehicleOf(s), v2 = UUID.randomUUID().toString();
        sendEvent(swapEvent(id, v1, v2));
        awaitStatus(id, "SIGNED");
        SettableClockConfig.CLOCK.setDate("2030-12-05");
        Resp r = buyout(id, version(id));
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        long v = r.body().get("version").asLong();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(outOf(id, "SellVehicle")).hasSize(2));
        Msg second = outOf(id, "SellVehicle").stream().filter(m -> v2.equals(m.json().get("vehicleId").asString()))
                .findFirst().orElseThrow();
        assertThat(second.key()).isEqualTo(v2);
        assertThat(second.json().get("buyoutDate").asString()).isEqualTo("2030-12-05");

        sendEvent(rejectedEvent(id, v1, "NOT_HELD")); // the late answer for the old car
        assertQuiet(id, "BUYING_OUT", v, "ContractBoughtOut");
        JsonNode c = get(id).body();
        assertThat(c.get("vehicle").get("id").asString()).isEqualTo(v2);
        assertThat(c.get("buyout").get("date").asString()).isEqualTo("2030-12-05");

        sendEvent(soldEvent(id, v2)); // the sale of V2 proceeds
        awaitOut(id, "ContractBoughtOut", 1);
    }

    ObjectNode swapEvent(String contractId, String oldVehicleId, String newVehicleId) {
        ObjectNode n = soldEvent(contractId, oldVehicleId);
        n.put("type", "VehicleSwapped");
        n.put("newVehicleId", newVehicleId);
        n.put("swapId", UUID.randomUUID().toString());
        n.put("newVin", "WVWZZZ1JZXW000123");
        n.put("newMake", "Skoda");
        n.put("newModel", "Octavia");
        n.put("swapDate", "2030-12-02");
        n.put("odometerKm", 7512);
        n.put("newStartKm", 300);
        return n;
    }

    // ---- Contract shows its buyout ----

    @Test
    void boughtOutContract() {
        JsonNode s = buyingOut("2030-12-10");
        String id = s.get("id").asString();
        String invoice = UUID.randomUUID().toString();
        sold(s);
        invoiced(s, invoice);
        awaitStatus(id, "CLOSED");
        JsonNode c = get(id).body();
        assertThat(c.get("finalInvoiceId").asString()).isEqualTo(invoice);
        assertThat(c.get("buyout").get("date").asString()).isEqualTo("2030-12-10");
        assertThat(c.get("buyout").get("requestedBy").asString()).isEqualTo("sales");
        assertThat(has(c.get("buyout"), "requestedAt")).isTrue();
        assertThat(has(c, "returnId")).isFalse();
        JsonNode viaBilling = call("GET", "/api/contracts/" + id, null, billing()).body();
        assertThat(viaBilling.get("buyout").get("date").asString()).isEqualTo("2030-12-10");
    }

    @Test
    void returnedContract() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        returned(s, UUID.randomUUID().toString(), vehicleOf(s));
        awaitStatus(id, "RETURNING");
        invoiced(s, UUID.randomUUID().toString());
        awaitStatus(id, "CLOSED");
        assertThat(has(get(id).body(), "buyout")).isFalse();
        assertThat(has(get(id).body(), "returnId")).isTrue();
    }

    @Test
    void windowStartOnTheDetail() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        assertThat(get(id).body().get("buyoutFrom").asString()).isEqualTo(WINDOW);
        assertThat(has(get(id).body(), "buyout")).isFalse();
        assertThat(call("GET", "/api/contracts/" + id, null, billing()).body().get("buyoutFrom").asString())
                .isEqualTo(WINDOW);
        JsonNode item = list("status=SIGNED&size=100", id);
        assertThat(item.has("buyoutFrom")).isFalse(); // detail only
    }

    @Test
    void buyoutOnTheList() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        JsonNode item = list("status=BUYING_OUT&size=100", id);
        assertThat(item.get("buyout").get("date").asString()).isEqualTo(WINDOW);
        assertThat(item.get("buyout").get("requestedBy").asString()).isEqualTo("sales");
        assertThat(item.has("buyoutFrom")).isFalse();
    }

    @Test
    void filterByBuyingOut() {
        JsonNode buying = buyingOut();
        JsonNode signedOne = signed();
        JsonNode closedOne = buyingOut();
        sold(closedOne);
        invoiced(closedOne, UUID.randomUUID().toString());
        awaitStatus(closedOne.get("id").asString(), "CLOSED");
        for (String[] f : new String[][] {{"BUYING_OUT", buying.get("id").asString()},
                {"SIGNED", signedOne.get("id").asString()}, {"CLOSED", closedOne.get("id").asString()}}) {
            Resp r = call("GET", "/api/contracts?size=100&status=" + f[0], null, sales());
            assertThat(r.status()).as(r.raw()).isEqualTo(200);
            assertThat(r.body().get("items").valueStream().map(n -> n.get("status").asString()))
                    .as(f[0]).isNotEmpty().containsOnly(f[0]);
            assertThat(r.body().get("items").valueStream().map(n -> n.get("id").asString())).contains(f[1]);
        }
    }

    JsonNode list(String query, String id) {
        Resp r = call("GET", "/api/contracts?" + query, null, sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return r.body().get("items").valueStream().filter(n -> id.equals(n.get("id").asString())).findFirst()
                .orElseThrow();
    }

    // ---- Close on the buyout invoice (contracts) ----

    @Test
    void closeOnTheBuyoutInvoice() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        String invoice = UUID.randomUUID().toString();
        invoiced(s, invoice);
        awaitStatus(id, "CLOSED");
        JsonNode c = get(id).body();
        assertThat(c.get("finalInvoiceId").asString()).isEqualTo(invoice);
        assertThat(has(c, "closedAt")).isTrue();
        assertThat(c.get("buyout").get("date").asString()).isEqualTo(WINDOW);
        assertQuiet(id, "CLOSED", c.get("version").asLong(), "ReleaseVehicle", "ContractBoughtOut");
    }

    @Test
    void lateOrRepeatedFinalInvoice() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        invoiced(s, UUID.randomUUID().toString());
        awaitStatus(id, "CLOSED");
        long v = version(id);
        invoiced(s, UUID.randomUUID().toString());
        assertQuiet(id, "CLOSED", v, "ReleaseVehicle");
        JsonNode signedOne = signed();
        String sid = signedOne.get("id").asString();
        long sv = version(sid);
        invoiced(signedOne, UUID.randomUUID().toString());
        assertQuiet(sid, "SIGNED", sv, "ReleaseVehicle");
    }

    @Test
    void billingIsDown() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        sold(s);
        awaitOut(id, "ContractBoughtOut", 1);
        long v = version(id);
        assertQuiet(id, "BUYING_OUT", v, "ReleaseVehicle");
        assertThat(cancel(id, v).status()).isEqualTo(409);
    }

    // ---- Sale replies are validated ----

    @Test
    void malformedSaleReplies(CapturedOutput log) {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        awaitOut(id, "SellVehicle", 1);
        long v = version(id);
        String vehicle = vehicleOf(s);
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        List<RecordMetadata> bad = new ArrayList<>();
        List<java.util.function.Consumer<ObjectNode>> breakers = List.of(
                e -> e.put("vehicleId", "not-a-uuid-" + marker),
                e -> e.remove("vehicleId"),
                e -> e.remove("eventId"),
                e -> e.put("eventId", "not-a-uuid-" + marker),
                e -> e.put("contractId", "not-a-uuid-" + marker),
                e -> e.remove("contractId"));
        for (var breaker : breakers) {
            ObjectNode e = soldEvent(id, vehicle);
            e.put("note", marker);
            breaker.accept(e);
            bad.add(sendEvent(id, e));
        }
        List<java.util.function.Consumer<ObjectNode>> reasons = List.of(
                e -> e.put("reason", "SOLD_OUT_" + marker),
                e -> e.put("reason", "not_held"),
                e -> e.put("reason", ""),
                e -> e.remove("reason"),
                e -> e.put("vehicleId", "not-a-uuid-" + marker));
        for (var breaker : reasons) {
            ObjectNode e = rejectedEvent(id, vehicle, "NOT_HELD");
            e.put("note", marker);
            breaker.accept(e);
            bad.add(sendEvent(id, e));
        }
        assertQuiet(id, "BUYING_OUT", v, "ContractBoughtOut");
        sold(s);
        awaitOut(id, "ContractBoughtOut", 1);
        assertThat(log.getAll()).doesNotContain(marker);
        bad.forEach(m -> assertLogsPosition(log.getAll(), m));
    }

    // ---- Contract events and outbox ----

    @Test
    void eventFields() throws Exception {
        JsonNode s = buyingOut("2030-12-10");
        String id = s.get("id").asString();
        sold(s);
        awaitOut(id, "SellVehicle", 1);
        awaitOut(id, "ContractBoughtOut", 1);
        for (String type : List.of("SellVehicle", "ContractBoughtOut")) {
            Path example = Path.of("../../docs/events/" + type + ".json");
            assertThat(example).as("catalog example").exists();
            Set<String> catalog = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
            Msg m = outOf(id, type).get(0);
            assertThat(new HashSet<>(m.json().propertyNames())).as(type).isEqualTo(catalog);
            assertThat(UUID.fromString(m.json().get("eventId").asString())).isNotNull();
            assertThat(Instant.parse(m.json().get("occurredAt").asString())).isNotNull();
            assertThat(m.raw()).doesNotContain("Olena").doesNotContain("Koval").doesNotContain("24000")
                    .doesNotContain("Volkswagen").doesNotContain("WVWZZZ").doesNotContain("sales");
        }
        assertThat(new HashSet<>(outOf(id, "SellVehicle").get(0).json().propertyNames()))
                .containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId", "buyoutDate");
        assertThat(new HashSet<>(outOf(id, "ContractBoughtOut").get(0).json().propertyNames()))
                .containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId");
        assertThat(outOf(id, "ContractBoughtOut").get(0).json().has("buyoutDate")).isFalse();
    }

    @Test
    void buyoutDateOnTheSale() {
        JsonNode s = buyingOut("2030-12-10");
        String id = s.get("id").asString();
        awaitOut(id, "SellVehicle", 1);
        Msg m = outOf(id, "SellVehicle").get(0);
        assertThat(m.json().get("buyoutDate").asString()).isEqualTo("2030-12-10");
        assertThat(m.key()).isEqualTo(vehicleOf(s));
    }

    @Test
    void rollbackLeavesNoCommand() {
        JsonNode s = signed();
        String id = s.get("id").asString();
        long v = version(id);
        SettableClockConfig.CLOCK.setDate(WINDOW);
        failOutboxInsert("SellVehicle", id);
        try {
            Resp r = buyout(id, v);
            assertThat(r.status()).as(r.raw()).isGreaterThanOrEqualTo(500);
            assertQuiet(id, "SIGNED", v, "SellVehicle");
            assertThat(has(get(id).body(), "buyout")).isFalse();
        } finally {
            dropFailure();
        }
        assertThat(buyout(id, v).status()).isEqualTo(202); // the rollback lost nothing
        awaitOut(id, "SellVehicle", 1);
    }

    @Test
    void rollbackLeavesNoEvent() {
        JsonNode s = buyingOut();
        String id = s.get("id").asString();
        long v = version(id);
        failOutboxInsert("ContractBoughtOut", id);
        try {
            sold(s);
            assertQuiet(id, "BUYING_OUT", v, "ContractBoughtOut");
        } finally {
            dropFailure();
        }
        // the listener retries the failed record: nothing was recorded as processed, the retry applies it once
        awaitOut(id, "ContractBoughtOut", 1);
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(outOf(id, "ContractBoughtOut")).hasSize(1));
    }

    void failOutboxInsert(String type, String contractId) {
        jdbc.execute("create table test_fail_outbox (contract_id text primary key)");
        jdbc.execute("""
                create function test_fail_outbox() returns trigger language plpgsql as $$
                begin
                  if new.payload::json->>'type' = '%s'
                     and exists (select 1 from test_fail_outbox where contract_id = new.payload::json->>'contractId') then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""".formatted(type));
        jdbc.execute("create trigger test_fail_outbox_trg before insert on outbox "
                + "for each row execute function test_fail_outbox()");
        jdbc.update("insert into test_fail_outbox values (?)", contractId);
    }

    void dropFailure() {
        jdbc.execute("drop trigger if exists test_fail_outbox_trg on outbox");
        jdbc.execute("drop function if exists test_fail_outbox()");
        jdbc.execute("drop table if exists test_fail_outbox");
    }
}
