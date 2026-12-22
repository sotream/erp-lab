package lab.erp.fleet.vehicle;

import java.time.Instant;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios of the vehicle-return capability. Test names follow the scenario names. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class})
class VehicleReturnTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final Duration WAIT = Duration.ofSeconds(5);
    static final String NOW = "2027-08-15T10:00:00Z";
    static final String START = "2027-01-01";

    record Resp(int status, String contentType, String location, JsonNode body, String text) {}

    /** The problem without {@code instance}, the request path: its random ids can contain any digit run. */
    private static String exceptInstance(Resp r) {
        ObjectNode fields = (ObjectNode) r.body().deepCopy();
        fields.remove("instance");
        return fields.toString();
    }

    record Leased(String vehicleId, String contractId) {}

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaContainer kafka;
    @Autowired MutableClock clock;

    RestClient http;
    KafkaProducer<String, String> producer;
    KafkaConsumer<String, String> consumer;
    final List<ConsumerRecord<String, String>> received = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        clock.set(NOW);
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
        consumer.subscribe(List.of(EVENTS));
    }

    @AfterEach
    void tearDown() {
        producer.close(Duration.ofSeconds(2));
        consumer.close(Duration.ofSeconds(2));
    }

    // ---- helpers ----

    Resp call(String token, String method, String path, String json) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            return new Resp(res.getStatusCode().value(), String.valueOf(res.getHeaders().getContentType()),
                    res.getHeaders().getFirst("Location"), text.isBlank() ? null : JSON.readTree(text), text);
        });
    }

    String fleet() { return TestJwt.token("fleet", "fleet-manager"); }

    Resp get(String path) { return call(fleet(), "GET", path, null); }

    JsonNode vehicle(String id) {
        Resp r = get("/api/fleet/vehicles/" + id);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    long version(String id) { return vehicle(id).get("version").asLong(); }

    String registerVehicle() {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles",
                "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":28990.00,\"mileageKm\":12}"
                        .formatted(vin));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    Resp move(String id, String status) {
        return call(fleet(), "POST", "/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"%s\",\"version\":%d}".formatted(status, version(id)));
    }

    void setMileage(String id, int km) {
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":%d,\"version\":%d}".formatted(km, version(id)));
        assertThat(r.status()).isEqualTo(200);
    }

    String command(String type, String contractId, String vehicleId, String startDate) {
        return ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"%s\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"%s}").formatted(UUID.randomUUID(), type, contractId,
                vehicleId, startDate == null ? "" : ",\"startDate\":\"" + startDate + "\"");
    }

    void send(String vehicleId, String payload) throws Exception {
        producer.send(new ProducerRecord<>(COMMANDS, vehicleId, payload)).get();
    }

    List<JsonNode> events(String contractId) {
        consumer.poll(Duration.ofMillis(200)).forEach(received::add);
        List<JsonNode> out = new ArrayList<>();
        for (var rec : received) {
            JsonNode n = JSON.readTree(rec.value());
            if (contractId.equals(n.path("contractId").asString())) {
                assertThat(rec.key()).as("event key").isEqualTo(contractId);
                out.add(n);
            }
        }
        return out;
    }

    JsonNode awaitEvent(String contractId, String type) {
        List<JsonNode> hit = new ArrayList<>();
        await().atMost(WAIT).untilAsserted(() -> {
            hit.clear();
            events(contractId).stream().filter(n -> type.equals(n.get("type").asString())).forEach(hit::add);
            assertThat(hit).as("%s for %s", type, contractId).isNotEmpty();
        });
        return hit.get(0);
    }

    /** Registers a vehicle (mileage 12) and leases it through ReserveVehicle with the given start date. */
    Leased lease(String startDate) throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        send(v, command("ReserveVehicle", c, v, startDate));
        awaitEvent(c, "VehicleReserved");
        return new Leased(v, c);
    }

    /** Sends ReleaseVehicle and waits until the vehicle has left LEASED, then checks where it went. */
    void release(Leased l, String expectedStatus) throws Exception {
        send(l.vehicleId(), command("ReleaseVehicle", l.contractId(), l.vehicleId(), null));
        await().atMost(WAIT).untilAsserted(
                () -> assertThat(vehicle(l.vehicleId()).get("status").asString()).isEqualTo(expectedStatus));
    }

    static String damage(String description, String amountJson) {
        return "{\"description\":\"%s\",\"amount\":%s}".formatted(description, amountJson);
    }

    static String body(long version, Object odometer, String damagesJson) {
        return "{\"version\":%d,\"odometerKm\":%s,\"damages\":%s}".formatted(version, odometer, damagesJson);
    }

    static String body(long version, Object odometer) { return body(version, odometer, "[]"); }

    Resp postReturn(String token, String vehicleId, String json) {
        return call(token, "POST", "/api/fleet/vehicles/" + vehicleId + "/return", json);
    }

    Resp record(String vehicleId, String json) { return postReturn(fleet(), vehicleId, json); }

    Resp recordNow(String vehicleId, Object odometer) {
        return record(vehicleId, body(version(vehicleId), odometer));
    }

    long returns(String vehicleId) {
        return jdbc.queryForObject("select count(*) from vehicle_return where vehicle_id = ?::uuid", Long.class,
                vehicleId);
    }

    long returnEventsInOutbox(String contractId) {
        return jdbc.queryForObject(
                "select count(*) from outbox where message_key = ? and payload like '%VehicleReturned%'", Long.class,
                contractId);
    }

    void assertNothingChanged(Leased l, long versionBefore) {
        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("version").asLong()).as("version").isEqualTo(versionBefore);
        assertThat(v.get("status").asString()).isEqualTo("LEASED");
        assertThat(returns(l.vehicleId())).as("returns stored").isZero();
        assertThat(returnEventsInOutbox(l.contractId())).as("VehicleReturned rows").isZero();
    }

    static Set<String> fieldNames(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.propertyNames().forEach(s::add);
        return s;
    }

    // ---- Record a return inspection ----

    @Test
    void returnDateIsTheBerlinDate() throws Exception {
        Leased l = lease(START);
        clock.set("2027-08-14T22:30:00Z");

        Resp r = recordNow(l.vehicleId(), 5000);

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("returnDate").asString()).isEqualTo("2027-08-15");
    }

    @Test
    void amountAsStringOrNumber() throws Exception {
        Leased l = lease(START);

        Resp r = record(l.vehicleId(), body(version(l.vehicleId()), 5000,
                "[" + damage("Scratch", "\"350\"") + "," + damage("Dent", "420.5") + "]"));

        assertThat(r.status()).isEqualTo(201);
        JsonNode lines = r.body().get("damages");
        assertThat(lines.get(0).get("amount").isString()).isTrue();
        assertThat(lines.get(0).get("amount").asString()).isEqualTo("350.00");
        assertThat(lines.get(1).get("amount").asString()).isEqualTo("420.50");
    }

    @Test
    void returnWithoutDamages() throws Exception {
        Leased l = lease(START);

        Resp r = record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[]"));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("damages")).isEmpty();
        assertThat(r.body().get("damagesTotal").asString()).isEqualTo("0.00");
    }

    // ---- A recorded return updates the vehicle ----

    @Test
    void returnWithTwoDamages() throws Exception {
        Leased l = lease(START);
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 11262, "["
                + damage("Scratch on the rear bumper", "350.00") + "," + damage("Cracked windscreen", "420.55") + "]"));

        assertThat(r.status()).isEqualTo(201);
        JsonNode ret = r.body();
        String id = ret.get("id").asString();
        assertThat(r.location()).endsWith("/api/fleet/returns/" + id);
        assertThat(ret.get("vehicleId").asString()).isEqualTo(l.vehicleId());
        assertThat(ret.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(ret.get("returnDate").asString()).isEqualTo("2027-08-15");
        assertThat(ret.get("startKm").asInt()).isEqualTo(12);
        assertThat(ret.get("odometerKm").asInt()).isEqualTo(11262);
        assertThat(ret.get("kmDriven").asInt()).isEqualTo(11250);
        assertThat(ret.get("damages").get(0).get("description").asString()).isEqualTo("Scratch on the rear bumper");
        assertThat(ret.get("damages").get(0).get("amount").asString()).isEqualTo("350.00");
        assertThat(ret.get("damages").get(1).get("description").asString()).isEqualTo("Cracked windscreen");
        assertThat(ret.get("damages").get(1).get("amount").asString()).isEqualTo("420.55");
        assertThat(ret.get("damagesTotal").asString()).isEqualTo("770.55");
        assertThat(ret.get("status").asString()).isEqualTo("RECORDED");
        assertThat(ret.get("recordedBy").asString()).isEqualTo("fleet");

        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("status").asString()).isEqualTo("LEASED");
        assertThat(v.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(v.get("mileageKm").asInt()).isEqualTo(11262);
        assertThat(v.get("version").asLong()).isEqualTo(before + 1);
        assertThat(v.get("returnId").asString()).isEqualTo(id);
    }

    @Test
    void readingEqualToTheRecordedMileage() throws Exception {
        Leased l = lease(START);
        setMileage(l.vehicleId(), 15000);
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 15000));

        assertThat(r.status()).isEqualTo(201);
        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("mileageKm").asInt()).isEqualTo(15000);
        assertThat(v.get("version").asLong()).isEqualTo(before + 1);
    }

    // ---- A return is allowed from the lease start date ----

    @Test
    void beforeTheStartDate() throws Exception {
        Leased l = lease(START);
        clock.set("2026-12-31T22:30:00Z");
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 5000));

        assertThat(r.status()).isEqualTo(409);
        assertThat(r.body().get("detail").asString())
                .isEqualTo("The lease starts on 2027-01-01. A return is possible from that day.");
        assertNothingChanged(l, before);
    }

    @Test
    void onTheStartDateInBerlin() throws Exception {
        Leased l = lease(START);
        clock.set("2026-12-31T23:30:00Z");

        Resp r = recordNow(l.vehicleId(), 5000);

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("returnDate").asString()).isEqualTo("2027-01-01");
    }

    @Test
    void leaseStartUnknown() throws Exception {
        Leased l = lease(null);
        clock.set("2020-01-01T10:00:00Z");

        Resp r = recordNow(l.vehicleId(), 5000);

        assertThat(r.status()).isEqualTo(201);
    }

    // ---- Return input is validated ----

    @Test
    void odometerBelowTheRecordedMileage() throws Exception {
        Leased l = lease(START);
        setMileage(l.vehicleId(), 15000);
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 14999));

        assertThat(r.status()).isEqualTo(422);
        assertThat(r.body().get("detail").asString()).contains("15000").contains("14999");
        assertNothingChanged(l, before);
    }

    @Test
    void damageLimits() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String eleven = "[" + String.join(",", java.util.Collections.nCopies(11, damage("x", "10.00"))) + "]";
        record Case(String name, String damages, String field) {}
        List<Case> cases = List.of(
                new Case("11 lines", eleven, "damages"),
                new Case("amount 20000.01", "[" + damage("x", "20000.01") + "]", "damages[0].amount"),
                new Case("amount 0.00", "[" + damage("x", "0.00") + "]", "damages[0].amount"),
                new Case("amount 10.005", "[" + damage("x", "10.005") + "]", "damages[0].amount"),
                new Case("blank description", "[" + damage("   ", "10.00") + "]", "damages[0].description"),
                new Case("201 characters", "[" + damage("x".repeat(201), "10.00") + "]", "damages[0].description"));
        for (Case c : cases) {
            Resp r = record(l.vehicleId(), body(v, 5000, c.damages()));
            assertThat(r.status()).as(c.name()).isEqualTo(400);
            assertThat(r.body().get("errors").toString()).as(c.name()).contains(c.field());
        }
        assertNothingChanged(l, v);
    }

    @Test
    void malformedBody() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        // field = substring the error list must name; echo = sent value that must not come back
        record Case(String name, String json, String field, String echo) {}
        List<Case> cases = List.of(
                new Case("damages missing", "{\"version\":%d,\"odometerKm\":5000}".formatted(v), "damages", null),
                new Case("damages null", "{\"version\":%d,\"odometerKm\":5000,\"damages\":null}".formatted(v), "damages", null),
                new Case("null line", body(v, 5000, "[null]"), "damages", null),
                new Case("amount abc", body(v, 5000, "[" + damage("x", "\"abc\"") + "]"), "amount", "abc"),
                new Case("amount 1e3", body(v, 5000, "[" + damage("x", "\"1e3\"") + "]"), "amount", "1e3"),
                new Case("amount -5", body(v, 5000, "[" + damage("x", "-5") + "]"), "amount", null),
                new Case("odometer 100.5", body(v, "100.5"), "odometerKm", "100.5"),
                new Case("odometer -1", body(v, -1), "odometerKm", null),
                new Case("no version", "{\"odometerKm\":5000,\"damages\":[]}", "version", null),
                new Case("NUL in description", body(v, 5000, "[" + damage("bad\\u0000text", "10.00") + "]"),
                        "description", "bad"));
        for (Case c : cases) {
            Resp r = record(l.vehicleId(), c.json());
            assertThat(r.status()).as(c.name()).isEqualTo(400);
            assertThat(r.body().get("errors").toString()).as(c.name()).contains(c.field());
            if (c.echo() != null) {
                assertThat(r.body().get("errors").toString() + r.body().path("detail").asString())
                        .as(c.name() + " echo").doesNotContain(c.echo());
            }
        }
        assertNothingChanged(l, v);
    }

    @Test
    void odometerUpperBound() throws Exception {
        Leased ok = lease(START);
        Leased over = lease(START);

        assertThat(recordNow(ok.vehicleId(), 2000000).status()).isEqualTo(201);
        Resp r = recordNow(over.vehicleId(), 2000001);

        assertThat(r.status()).isEqualTo(400);
        assertThat(r.body().get("errors").toString()).contains("odometerKm").doesNotContain("2000001");
        assertThat(returns(over.vehicleId())).isZero();
    }

    @Test
    void largestAllowedDamage() throws Exception {
        Leased l = lease(START);
        String lines = "[" + String.join(",", java.util.Collections.nCopies(10, damage("Total loss part", "20000.00"))) + "]";

        Resp r = record(l.vehicleId(), body(version(l.vehicleId()), 5000, lines));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("damagesTotal").asString()).isEqualTo("200000.00");
    }

    // ---- Return checks run in a fixed order ----

    @Test
    void vehicleNotLeased() throws Exception {
        String inStock = registerVehicle();
        String inService = registerVehicle();
        assertThat(move(inService, "IN_SERVICE").status()).isEqualTo(200);
        String sold = registerVehicle();
        assertThat(move(sold, "SOLD").status()).isEqualTo(200);

        for (String id : List.of(inStock, inService, sold)) {
            long before = version(id);
            assertThat(recordNow(id, 5000).status()).as(vehicle(id).get("status").asString()).isEqualTo(409);
            assertThat(version(id)).isEqualTo(before);
            assertThat(returns(id)).isZero();
        }
    }

    @Test
    void contractCancelledBeforeItsStart() throws Exception {
        Leased l = lease(START);
        release(l, "IN_STOCK");
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 5000));

        assertThat(r.status()).isEqualTo(409);
        assertThat(vehicle(l.vehicleId()).get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(version(l.vehicleId())).isEqualTo(before);
        assertThat(returnEventsInOutbox(l.contractId())).isZero();
    }

    @Test
    void contractClosedAfterAReturnWithoutDamages() throws Exception {
        Leased l = lease(START);
        assertThat(recordNow(l.vehicleId(), 5000).status()).isEqualTo(201);
        release(l, "IN_STOCK");
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 6000));

        assertThat(r.status()).isEqualTo(409);
        assertThat(vehicle(l.vehicleId()).get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(version(l.vehicleId())).isEqualTo(before);
        assertThat(returnEventsInOutbox(l.contractId())).isEqualTo(1);
    }

    @Test
    void contractClosedAfterAReturnWithADamage() throws Exception {
        Leased l = lease(START);
        assertThat(record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[" + damage("Dent", "10.00") + "]"))
                .status()).isEqualTo(201);
        release(l, "IN_SERVICE");
        long before = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(before, 6000));

        assertThat(r.status()).isEqualTo(409);
        assertThat(vehicle(l.vehicleId()).get("status").asString()).isEqualTo("IN_SERVICE");
        assertThat(version(l.vehicleId())).isEqualTo(before);
        assertThat(returnEventsInOutbox(l.contractId())).isEqualTo(1);
    }

    // ---- vehicle-return: a damaged return sends the vehicle to service ----

    @Test
    void returnWithADamageSendsTheVehicleToService() throws Exception {
        Leased l = lease(START);
        String id = record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[" + damage("Dent", "10.00") + "]"))
                .body().get("id").asString();

        release(l, "IN_SERVICE");

        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("contractId").isNull()).isTrue();
        await().atMost(WAIT).untilAsserted(
                () -> assertThat(get("/api/fleet/returns/" + id).body().get("status").asString()).isEqualTo("COMPLETED"));
    }

    @Test
    void returnWithoutDamagesGoesBackToStock() throws Exception {
        Leased l = lease(START);
        assertThat(record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[]")).status()).isEqualTo(201);

        release(l, "IN_STOCK");

        assertThat(vehicle(l.vehicleId()).get("contractId").isNull()).isTrue();
    }

    @Test
    void fromTheWorkshopBackToStock() throws Exception {
        Leased l = lease(START);
        assertThat(record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[" + damage("Dent", "10.00") + "]"))
                .status()).isEqualTo(201);
        release(l, "IN_SERVICE");

        Resp r = move(l.vehicleId(), "IN_STOCK");

        assertThat(r.status()).isEqualTo(200);
        assertThat(vehicle(l.vehicleId()).get("status").asString()).isEqualTo("IN_STOCK");
    }

    @Test
    void returnTwice() throws Exception {
        Leased l = lease(START);
        Resp first = record(l.vehicleId(), body(version(l.vehicleId()), 5000, "[" + damage("Dent", "10.00") + "]"));
        assertThat(first.status()).isEqualTo(201);
        String id = first.body().get("id").asString();
        long current = version(l.vehicleId());

        Resp second = record(l.vehicleId(), body(current, 6000));

        assertThat(second.status()).isEqualTo(409);
        assertThat(get("/api/fleet/returns/" + id).body().get("odometerKm").asInt()).isEqualTo(5000);
        assertThat(returns(l.vehicleId())).isEqualTo(1);
        assertThat(version(l.vehicleId())).isEqualTo(current);
        awaitEvent(l.contractId(), "VehicleReturned");
        assertThat(returnEventsInOutbox(l.contractId())).isEqualTo(1);
    }

    @Test
    void openReturnIsReportedBeforeTheStartDate() throws Exception {
        Leased l = lease(START);
        assertThat(recordNow(l.vehicleId(), 5000).status()).isEqualTo(201);
        clock.set("2026-12-31T22:30:00Z");

        Resp second = recordNow(l.vehicleId(), 6000);

        assertThat(second.status()).isEqualTo(409);
        assertThat(second.body().path("detail").asString()).doesNotContain("The lease starts on");
    }

    @Test
    void twoReturnsAtTheSameTime() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Resp>> fs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return record(l.vehicleId(), body(v, 5000));
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Resp> f : fs) statuses.add(f.get().status());
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(returns(l.vehicleId())).isEqualTo(1);
        awaitEvent(l.contractId(), "VehicleReturned");
        assertThat(returnEventsInOutbox(l.contractId())).isEqualTo(1);
    }

    @Test
    void staleVersion() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(v + 7, 5000));

        assertThat(r.status()).isEqualTo(409);
        assertNothingChanged(l, v);
    }

    @Test
    void unknownVehicleWinsOverABadVersion() {
        Resp r = record(UUID.randomUUID().toString(), body(99, 5000));

        assertThat(r.status()).isEqualTo(404);
    }

    @Test
    void beforeTheStartDateWinsOverALowReading() throws Exception {
        Leased l = lease(START);
        setMileage(l.vehicleId(), 15000);
        clock.set("2026-12-31T22:30:00Z");
        long v = version(l.vehicleId());

        Resp r = record(l.vehicleId(), body(v, 14999));

        assertThat(r.status()).isEqualTo(409);
        assertNothingChanged(l, v);
    }

    @Test
    void shapeIsCheckedBeforeTheVehicleExists() {
        Resp r = record(UUID.randomUUID().toString(), "{\"version\":1,\"odometerKm\":-1,\"damages\":[]}");

        assertThat(r.status()).isEqualTo(400);
    }

    // ---- Read a return ----

    @Test
    void readAfterRecording() throws Exception {
        Leased l = lease(START);
        Resp rec = record(l.vehicleId(), body(version(l.vehicleId()), 11262, "["
                + damage("Scratch on the rear bumper", "350.00") + "," + damage("Cracked windscreen", "420.55") + "]"));
        String id = rec.body().get("id").asString();

        Resp r = get("/api/fleet/returns/" + id);

        assertThat(r.status()).isEqualTo(200);
        assertThat(fieldNames(r.body())).containsExactlyInAnyOrder("id", "vehicleId", "contractId", "returnDate",
                "startKm", "odometerKm", "kmDriven", "priorKm", "damages", "damagesTotal", "status", "recordedBy",
                "recordedAt", "completedAt");
        assertThat(r.body().get("priorKm").asInt()).isZero();
        assertThat(r.body().get("id").asString()).isEqualTo(id);
        assertThat(r.body().get("returnDate").asString()).isEqualTo("2027-08-15");
        assertThat(r.body().get("startKm").asInt()).isEqualTo(12);
        assertThat(r.body().get("kmDriven").asInt()).isEqualTo(11250);
        assertThat(r.body().get("damagesTotal").asString()).isEqualTo("770.55");
        assertThat(r.body().get("damages").get(1).get("amount").asString()).isEqualTo("420.55");
        assertThat(r.body().get("status").asString()).isEqualTo("RECORDED");
        assertThat(r.body().get("recordedBy").asString()).isEqualTo("fleet");
        assertThat(r.body().get("recordedAt").isString()).isTrue();
        assertThat(r.body().get("completedAt").isNull()).isTrue();
    }

    @Test
    void readAReturnAfterASwap() throws Exception {
        Leased l = lease(START);
        // no swap endpoint yet in 2.2a: the replacement carries 7500 km by SQL
        jdbc.update("update vehicle set lease_prior_km = 7500, lease_start_km = 300 where id = ?::uuid", l.vehicleId());
        setMileage(l.vehicleId(), 300);
        String id = record(l.vehicleId(), body(version(l.vehicleId()), 4300)).body().get("id").asString();

        Resp r = get("/api/fleet/returns/" + id);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("priorKm").asInt()).isEqualTo(7500);
        assertThat(r.body().get("startKm").asInt()).isEqualTo(300);
        assertThat(r.body().get("kmDriven").asInt()).isEqualTo(4000);
    }

    @Test
    void unknownReturn() {
        for (String id : List.of("00000000-0000-0000-0000-00000000abcd", "not-a-uuid-4711")) {
            Resp r = get("/api/fleet/returns/" + id);
            assertThat(r.status()).as(id).isEqualTo(404);
            assertThat(r.contentType()).contains("problem+json");
            assertThat(r.body().get("detail").asString()).isEqualTo("Return not found");
            assertThat(r.text()).as(id).doesNotContain("abcd").doesNotContain("4711");
        }
    }

    // ---- Return access by role ----

    @Test
    void salesCannotRecordAReturn() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String sales = TestJwt.token("sales", "sales");

        assertThat(postReturn(sales, l.vehicleId(), body(v, 5000)).status()).isEqualTo(403);
        assertThat(postReturn(sales, l.vehicleId(), "{\"odometerKm\":-1}").status()).isEqualTo(403);
        assertNothingChanged(l, v);
    }

    @Test
    void adminRecordsAReturn() throws Exception {
        Leased l = lease(START);

        Resp r = postReturn(TestJwt.token("admin", "admin"), l.vehicleId(), body(version(l.vehicleId()), 5000));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("recordedBy").asString()).isEqualTo("admin");
    }

    @Test
    void tokenWithoutPreferredUsernameIsForbiddenBeforeValidation() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String token = TestJwt.withoutUsername("fleet-manager");

        assertThat(postReturn(token, l.vehicleId(), body(v, 5000)).status()).isEqualTo(403);
        assertThat(postReturn(token, l.vehicleId(), "{\"odometerKm\":-1}").status()).isEqualTo(403);
        assertNothingChanged(l, v);
    }

    @Test
    void whoReadsAReturn() throws Exception {
        Leased l = lease(START);
        String id = record(l.vehicleId(), body(version(l.vehicleId()), 5000)).body().get("id").asString();
        String path = "/api/fleet/returns/" + id;

        assertThat(call(TestJwt.token("fleet", "fleet-manager"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("admin", "admin"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("acc", "accountant"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("sales", "sales"), "GET", path, null).status()).isEqualTo(403);
        assertThat(call(TestJwt.token("credit", "credit-officer"), "GET", path, null).status()).isEqualTo(403);
        Resp sales = call(TestJwt.token("sales", "sales"), "GET", "/api/fleet/vehicles/" + l.vehicleId(), null);
        assertThat(sales.status()).isEqualTo(200);
        assertThat(sales.body().get("returnId").asString()).isEqualTo(id);
    }

    @Test
    void billingReadsAReturn() throws Exception {
        Leased l = lease(START);
        String id = record(l.vehicleId(), body(version(l.vehicleId()), 5000)).body().get("id").asString();

        Resp r = call(TestJwt.token("billing", "billing-service"), "GET", "/api/fleet/returns/" + id, null);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("id").asString()).isEqualTo(id);
    }

    @Test
    void billingCannotUseTheRestOfFleet() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String billing = TestJwt.token("billing", "billing-service");

        assertThat(call(billing, "GET", "/api/fleet/vehicles", null).status()).isEqualTo(403);
        assertThat(call(billing, "GET", "/api/fleet/vehicles/" + l.vehicleId(), null).status()).isEqualTo(403);
        assertThat(postReturn(billing, l.vehicleId(), body(v, 5000)).status()).isEqualTo(403);
        assertThat(call(billing, "POST", "/api/fleet/vehicles/" + l.vehicleId() + "/swap",
                "{\"version\":%d,\"replacementVehicleId\":\"%s\",\"odometerKm\":5000,\"damages\":[]}"
                        .formatted(v, UUID.randomUUID())).status()).isEqualTo(403);
        assertNothingChanged(l, v);
    }

    @Test
    void noToken() throws Exception {
        Leased l = lease(START);
        String path = "/api/fleet/returns/" + UUID.randomUUID();

        assertThat(postReturn(null, l.vehicleId(), body(1, 5000)).status()).isEqualTo(401);
        assertThat(postReturn(TestJwt.wrongKey("fleet", "fleet-manager"), l.vehicleId(), body(1, 5000)).status())
                .isEqualTo(401);
        assertThat(call(null, "GET", path, null).status()).isEqualTo(401);
        assertThat(call(TestJwt.expired("fleet", "fleet-manager"), "GET", path, null).status()).isEqualTo(401);
    }

    @Test
    void errorBodiesAndLogsHoldNoDamageTextOrAmounts() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String text = "SECRET-bumper-" + UUID.randomUUID();
        String lines = "[" + damage(text, "4321.09") + "]";
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
        try {
            List<Resp> failures = List.of(
                    postReturn(TestJwt.token("sales", "sales"), l.vehicleId(), body(v, 5000, lines)),
                    record(l.vehicleId(), body(v + 5, 5000, lines)),
                    record(l.vehicleId(), body(v, 5000, "[" + damage(text, "4321.095") + "]")),
                    record(UUID.randomUUID().toString(), body(v, 5000, lines)));
            setMileage(l.vehicleId(), 9000);
            Resp low = record(l.vehicleId(), body(version(l.vehicleId()), 8000, lines));
            assertThat(low.status()).isEqualTo(422);
            assertThat(record(l.vehicleId(), body(version(l.vehicleId()), 9500, lines)).status()).isEqualTo(201);

            for (Resp f : failures) assertThat(exceptInstance(f)).doesNotContain(text).doesNotContain("4321");
            assertThat(exceptInstance(low)).doesNotContain(text).doesNotContain("4321");
            String all = String.join("\n", logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
            assertThat(all).doesNotContain(text).doesNotContain("4321.09");
        } finally {
            root.detachAppender(logs);
        }
    }

    // ---- Return event ----

    @Test
    void eventFields() throws Exception {
        Leased l = lease(START);
        Resp r = record(l.vehicleId(), body(version(l.vehicleId()), 11262, "[" + damage("Scratch", "350.00") + "]"));
        String returnId = r.body().get("id").asString();

        JsonNode event = awaitEvent(l.contractId(), "VehicleReturned");

        assertThat(fieldNames(event)).containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId",
                "vehicleId", "returnId");
        assertThat(event.get("vehicleId").asString()).isEqualTo(l.vehicleId());
        assertThat(event.get("returnId").asString()).isEqualTo(returnId);
        assertThat(events(l.contractId()).stream().filter(n -> n.get("type").asString().equals("VehicleReturned")))
                .hasSize(1);
        // Every field is checked, so no mileage, damage text or amount can be in it.
        assertThat(event.get("type").asString()).isEqualTo("VehicleReturned");
        assertThat(event.get("tenantId").asString()).isEqualTo("acme");
        assertThat(event.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(UUID.fromString(event.get("eventId").asString())).isNotNull();
        assertThat(Instant.parse(event.get("occurredAt").asString())).isNotNull();
        Path file = Path.of("../../docs/events/VehicleReturned.json");
        assertThat(file).as("event catalog example").exists();
        assertThat(fieldNames(event)).isEqualTo(fieldNames(JSON.readTree(Files.readString(file))));
    }

    @Test
    void rollbackLeavesNoEvent() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        // The return updates the vehicle row; this deferred trigger fails the commit after the outbox row was written.
        String trigger = "fail_return_" + l.vehicleId().replace("-", "");
        jdbc.execute("create or replace function fail_return() returns trigger language plpgsql as "
                + "$$ begin raise exception 'forced rollback'; end $$");
        jdbc.execute("create constraint trigger %s after update on vehicle deferrable initially deferred ".formatted(trigger)
                + "for each row when (new.id = '%s'::uuid) execute function fail_return()".formatted(l.vehicleId()));
        try {
            Resp r = record(l.vehicleId(), body(v, 5000, "[" + damage("Dent", "10.00") + "]"));

            assertThat(r.status()).isGreaterThanOrEqualTo(500);
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(events(l.contractId()).stream().filter(n -> n.get("type").asString().equals("VehicleReturned")))
                        .isEmpty();
                assertNothingChanged(l, v);
            });
        } finally {
            jdbc.execute("drop trigger " + trigger + " on vehicle");
        }
    }

    // ---- fleet-vehicles: km between reserve and start count as driven ----

    @Test
    void kmBetweenReserveAndStartCountAsDriven() throws Exception {
        clock.set("2027-07-01T10:00:00Z");
        Leased l = lease("2027-08-01");
        setMileage(l.vehicleId(), 60);
        clock.set("2027-08-15T10:00:00Z");

        Resp r = recordNow(l.vehicleId(), 1060);

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("startKm").asInt()).isEqualTo(12);
        assertThat(r.body().get("kmDriven").asInt()).isEqualTo(1048);
    }

    // ---- 7.2 fix: the return version is compared by value ----

    @Test
    void returnOfAVehicleAtVersion200() throws Exception {
        Leased l = lease(START);
        jdbc.update("update vehicle set version = 200 where id = ?::uuid", l.vehicleId());

        Resp r = record(l.vehicleId(), body(200, 5000));

        assertThat(r.status()).isEqualTo(201);
        assertThat(version(l.vehicleId())).isEqualTo(201);
    }

    @Test
    void staleVersionAtVersion200() throws Exception {
        Leased l = lease(START);
        jdbc.update("update vehicle set version = 200 where id = ?::uuid", l.vehicleId());

        Resp r = record(l.vehicleId(), body(199, 5000));

        assertThat(r.status()).isEqualTo(409);
        assertNothingChanged(l, 200);
    }

    // ---- 7.5 fix: preferred_username cap and only a unique violation is "already recorded" ----

    @Test
    void usernameOf256CharsIsForbidden() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        String token = TestJwt.token("u".repeat(256), "fleet-manager");

        Resp r = postReturn(token, l.vehicleId(), body(v, 5000));

        assertThat(r.status()).isEqualTo(403);
        assertNothingChanged(l, v);
    }

    @Test
    void nonUniqueIntegrityErrorIsNotAlreadyRecorded() throws Exception {
        Leased l = lease(START);
        long v = version(l.vehicleId());
        // Asserts: a check_violation (23514) on insert gives a server error (>= 500), not the 409 "already recorded".
        jdbc.execute("create or replace function fail_return_insert() returns trigger language plpgsql as "
                + "$$ begin raise exception 'forced check' using errcode = 'check_violation'; end $$");
        jdbc.execute("create trigger fail_return_insert before insert on vehicle_return "
                + "for each row execute function fail_return_insert()");
        try {
            Resp r = record(l.vehicleId(), body(v, 5000, "[" + damage("Dent", "10.00") + "]"));

            assertThat(r.status()).isNotEqualTo(409).isGreaterThanOrEqualTo(500);
            assertThat(r.text()).doesNotContain("already recorded");
            assertNothingChanged(l, v);
        } finally {
            jdbc.execute("drop trigger fail_return_insert on vehicle_return");
        }
    }

    // ---- 7.6 pin: returnId belongs to the vehicle with the open return only ----

    @Test
    void returnIdOnlyOnTheVehicleWithAnOpenReturn() throws Exception {
        Leased withReturn = lease(START);
        Leased without = lease(START);
        String id = recordNow(withReturn.vehicleId(), 5000).body().get("id").asString();

        JsonNode a = vehicle(withReturn.vehicleId());
        JsonNode b = vehicle(without.vehicleId());
        assertThat(a.get("returnId").asString()).isEqualTo(id);
        assertThat(b.get("returnId").isNull()).isTrue();

        for (String path : new String[] {"/api/fleet/vehicles?size=100", "/api/fleet/vehicles?status=LEASED&page=0&size=100"}) {
            JsonNode items = get(path).body().get("items");
            int seen = 0;
            for (JsonNode it : items) {
                String vid = it.get("id").asString();
                if (vid.equals(withReturn.vehicleId())) {
                    assertThat(it.get("returnId").asString()).as(path).isEqualTo(id);
                    seen++;
                } else if (vid.equals(without.vehicleId())) {
                    assertThat(it.get("returnId").isNull()).as(path).isTrue();
                    seen++;
                }
            }
            assertThat(seen).as("both vehicles on " + path).isEqualTo(2);
        }
    }
}
