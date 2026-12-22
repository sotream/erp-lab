package lab.erp.fleet.vehicle;

import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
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
import lab.erp.messaging.OutboxWriter;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios of the vehicle-swap capability. Test names follow the scenario names. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class})
class VehicleSwapTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final Duration WAIT = Duration.ofSeconds(15);
    static final String NOW = "2027-05-10T10:00:00Z";
    static final String START = "2027-01-01";

    record Resp(int status, String contentType, String location, JsonNode body, String text) {}

    /** The problem without {@code instance}, the request path: its random ids can contain any digit run. */
    private static String exceptInstance(Resp r) {
        ObjectNode fields = (ObjectNode) r.body().deepCopy();
        fields.remove("instance");
        return fields.toString();
    }

    record Lease(String vehicleId, String contractId) {}

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaContainer kafka;
    @Autowired MutableClock clock;
    @MockitoSpyBean OutboxWriter outboxWriter;
    @Autowired TransactionTemplate tx;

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

    String status(String id) { return vehicle(id).get("status").asString(); }

    /** Registers an in-stock vehicle with the given list price and mileage. */
    String stock(String price, int mileage) {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles",
                "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"%s\",\"mileageKm\":%d}"
                        .formatted(vin, price, mileage));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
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

    List<JsonNode> eventsOf(String contractId, String type) {
        return events(contractId).stream().filter(n -> type.equals(n.get("type").asString())).toList();
    }

    JsonNode awaitEvent(String contractId, String type) {
        List<JsonNode> hit = new ArrayList<>();
        await().atMost(WAIT).untilAsserted(() -> {
            hit.clear();
            hit.addAll(eventsOf(contractId, type));
            assertThat(hit).as("%s for %s", type, contractId).isNotEmpty();
        });
        return hit.get(0);
    }

    /** Registers a vehicle with the given price and mileage and leases it through ReserveVehicle. */
    Lease lease(String price, int mileage, String startDate) throws Exception {
        String v = stock(price, mileage);
        String c = UUID.randomUUID().toString();
        send(v, command("ReserveVehicle", c, v, startDate));
        awaitEvent(c, "VehicleReserved");
        return new Lease(v, c);
    }

    /** The worked example's leased vehicle: list price 24000.00, handover mileage 12, lease start 2027-01-01. */
    Lease lease() throws Exception { return lease("24000.00", 12, START); }

    static String damage(String description, String amountJson) {
        return "{\"description\":\"%s\",\"amount\":%s}".formatted(description, amountJson);
    }

    static String swapBody(Object version, Object replacement, Object odometer, String damagesJson) {
        return "{\"version\":%s,\"replacementVehicleId\":%s,\"odometerKm\":%s,\"damages\":%s}".formatted(version,
                replacement instanceof String s ? "\"" + s + "\"" : replacement, odometer, damagesJson);
    }

    static String swapBody(Object version, Object replacement, Object odometer) {
        return swapBody(version, replacement, odometer, "[]");
    }

    Resp postSwap(String token, String vehicleId, String json) {
        return call(token, "POST", "/api/fleet/vehicles/" + vehicleId + "/swap", json);
    }

    Resp swap(String vehicleId, String json) { return postSwap(fleet(), vehicleId, json); }

    /** Swaps with the vehicle's current version, no damages. */
    Resp swapNow(Lease l, String replacementId, int odometer) {
        return swap(l.vehicleId(), swapBody(version(l.vehicleId()), replacementId, odometer));
    }

    Resp postReturn(String vehicleId, String json) {
        return call(fleet(), "POST", "/api/fleet/vehicles/" + vehicleId + "/return", json);
    }

    static String returnBody(long version, int odometer) {
        return "{\"version\":%d,\"odometerKm\":%d,\"damages\":[]}".formatted(version, odometer);
    }

    void setMileage(String id, int km) {
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":%d,\"version\":%d}".formatted(km, version(id)));
        assertThat(r.status()).isEqualTo(200);
    }

    long swaps(String contractId) {
        return jdbc.queryForObject("select count(*) from vehicle_swap where contract_id = ?::uuid", Long.class,
                contractId);
    }

    long swapEventsInOutbox(String contractId) {
        return jdbc.queryForObject(
                "select count(*) from outbox where message_key = ? and payload like '%VehicleSwapped%'", Long.class,
                contractId);
    }

    long returnEventsInOutbox(String contractId) {
        return jdbc.queryForObject(
                "select count(*) from outbox where message_key = ? and payload like '%VehicleReturned%'", Long.class,
                contractId);
    }

    void assertNothingChanged(Lease l, long versionBefore, String replacementId, long replacementVersionBefore) {
        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("version").asLong()).as("leased version").isEqualTo(versionBefore);
        assertThat(v.get("status").asString()).isEqualTo("LEASED");
        assertThat(v.get("contractId").asString()).isEqualTo(l.contractId());
        if (replacementId != null) {
            JsonNode r = vehicle(replacementId);
            assertThat(r.get("version").asLong()).as("replacement version").isEqualTo(replacementVersionBefore);
            assertThat(r.get("status").asString()).isEqualTo("IN_STOCK");
        }
        assertThat(swaps(l.contractId())).as("swaps stored").isZero();
        assertThat(swapEventsInOutbox(l.contractId())).as("VehicleSwapped rows").isZero();
    }

    void assertNothingChanged(Lease l, long versionBefore, String replacementId) {
        assertNothingChanged(l, versionBefore, replacementId, replacementId == null ? 0 : version(replacementId));
    }

    static Set<String> fieldNames(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.propertyNames().forEach(s::add);
        return s;
    }

    static void assertErrorOn(Resp r, String field) {
        assertThat(r.body().path("errors").toString()).as("errors of " + r.text()).contains("\"" + field + "\"");
    }

    /** The worked example: swap of the leased vehicle for a 25500.00 car with mileage 300, reading 7512, one damage. */
    record Example(Lease leased, String replacement, Resp swap) {}

    Example workedExample() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);
        Resp s = swap(l.vehicleId(), swapBody(version(l.vehicleId()), r, 7512, "[" + damage("Dented door", "420.00") + "]"));
        assertThat(s.status()).as(s.text()).isEqualTo(201);
        return new Example(l, r, s);
    }

    // ---- Swap the vehicle of an active lease ----

    @Test
    void swapWithOneDamage() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);

        Resp s = swap(l.vehicleId(), swapBody(version(l.vehicleId()), r, 7512, "[" + damage("Dented door", "420.00") + "]"));

        assertThat(s.status()).isEqualTo(201);
        JsonNode b = s.body();
        assertThat(s.location()).endsWith("/api/fleet/swaps/" + b.get("id").asString());
        assertThat(b.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(b.get("oldVehicleId").asString()).isEqualTo(l.vehicleId());
        assertThat(b.get("newVehicleId").asString()).isEqualTo(r);
        assertThat(b.get("swapDate").asString()).isEqualTo("2027-05-10");
        assertThat(b.get("startKm").asInt()).isEqualTo(12);
        assertThat(b.get("odometerKm").asInt()).isEqualTo(7512);
        assertThat(b.get("kmDriven").asInt()).isEqualTo(7500);
        assertThat(b.get("priorKm").asInt()).isZero();
        assertThat(b.get("newStartKm").asInt()).isEqualTo(300);
        assertThat(b.get("damages")).hasSize(1);
        assertThat(b.get("damages").get(0).get("description").asString()).isEqualTo("Dented door");
        assertThat(b.get("damages").get(0).get("amount").asString()).isEqualTo("420.00");
        assertThat(b.get("damagesTotal").asString()).isEqualTo("420.00");
        assertThat(b.get("oldVehicleStatus").asString()).isEqualTo("IN_SERVICE");
        assertThat(b.get("recordedBy").asString()).isEqualTo("fleet");
    }

    @Test
    void swapWithoutDamages() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);

        Resp s = swap(l.vehicleId(), swapBody(version(l.vehicleId()), r, 7512, "[]"));

        assertThat(s.status()).isEqualTo(201);
        assertThat(s.body().get("damages")).isEmpty();
        assertThat(s.body().get("damagesTotal").asString()).isEqualTo("0.00");
        assertThat(s.body().get("oldVehicleStatus").asString()).isEqualTo("IN_STOCK");
    }

    @Test
    void swapDateIsTheBerlinDate() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 300);
        clock.set("2027-05-09T22:30:00Z");

        Resp s = swapNow(l, r, 500);

        assertThat(s.status()).isEqualTo(201);
        assertThat(s.body().get("swapDate").asString()).isEqualTo("2027-05-10");
    }

    // ---- A swap moves both vehicles at once ----

    @Test
    void bothVehiclesAfterTheSwap() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);
        long oldBefore = version(l.vehicleId());
        long newBefore = version(r);

        Resp s = swap(l.vehicleId(), swapBody(oldBefore, r, 7512, "[" + damage("Dented door", "420.00") + "]"));

        assertThat(s.status()).isEqualTo(201);
        JsonNode old = vehicle(l.vehicleId());
        assertThat(old.get("status").asString()).isEqualTo("IN_SERVICE");
        assertThat(old.get("mileageKm").asInt()).isEqualTo(7512);
        assertThat(old.get("contractId").isNull()).isTrue();
        assertThat(old.get("leaseStartDate").isNull()).isTrue();
        assertThat(old.get("version").asLong()).isEqualTo(oldBefore + 1);
        JsonNode neu = vehicle(r);
        assertThat(neu.get("status").asString()).isEqualTo("LEASED");
        assertThat(neu.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(neu.get("leaseStartDate").asString()).isEqualTo(START);
        assertThat(neu.get("mileageKm").asInt()).isEqualTo(300);
        assertThat(neu.get("version").asLong()).isEqualTo(newBefore + 1);
    }

    @Test
    void oldVehicleWithoutDamages() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);

        assertThat(swapNow(l, r, 7512).status()).isEqualTo(201);

        JsonNode old = vehicle(l.vehicleId());
        assertThat(old.get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(old.get("contractId").isNull()).isTrue();
    }

    @Test
    void rollbackMovesNothing() throws Exception {
        Lease l = lease();
        String r = stock("25500.00", 300);
        long v = version(l.vehicleId());
        long rv = version(r);
        // append() is MANDATORY-transactional, so the stubbing call needs a transaction too
        tx.executeWithoutResult(t -> doThrow(new IllegalStateException("forced outbox failure")).when(outboxWriter)
                .append(any(), any(), eq("VehicleSwapped"), any()));

        Resp s = swap(l.vehicleId(), swapBody(v, r, 7512, "[" + damage("Dent", "10.00") + "]"));

        assertThat(s.status()).isGreaterThanOrEqualTo(500);
        assertNothingChanged(l, v, r, rv);
        assertThat(vehicle(l.vehicleId()).get("mileageKm").asInt()).isEqualTo(12);
        assertThat(jdbc.queryForObject("select count(*) from vehicle_swap_damage d join vehicle_swap s on s.id = d.swap_id"
                + " where s.contract_id = ?::uuid", Long.class, l.contractId())).isZero();
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(eventsOf(l.contractId(), "VehicleSwapped")).isEmpty());
    }

    // ---- Km driven carry over to the replacement ----

    @Test
    void returnAfterASwap() throws Exception {
        Example e = workedExample();
        clock.set("2027-08-15T10:00:00Z");

        Resp ret = postReturn(e.replacement(), returnBody(version(e.replacement()), 4300));

        assertThat(ret.status()).isEqualTo(201);
        assertThat(ret.body().get("startKm").asInt()).isEqualTo(300);
        assertThat(ret.body().get("odometerKm").asInt()).isEqualTo(4300);
        assertThat(ret.body().get("kmDriven").asInt()).isEqualTo(4000);
        assertThat(ret.body().get("priorKm").asInt()).isEqualTo(7500);
    }

    @Test
    void secondSwapOfTheSameLease() throws Exception {
        Example e = workedExample();
        String third = stock("25000.00", 50);

        Resp second = swapNow(new Lease(e.replacement(), e.leased().contractId()), third, 2300);

        assertThat(second.status()).as(second.text()).isEqualTo(201);
        assertThat(second.body().get("startKm").asInt()).isEqualTo(300);
        assertThat(second.body().get("priorKm").asInt()).isEqualTo(7500);
        assertThat(second.body().get("kmDriven").asInt()).isEqualTo(2000);
        assertThat(second.body().get("newStartKm").asInt()).isEqualTo(50);
        clock.set("2027-08-15T10:00:00Z");
        Resp ret = postReturn(third, returnBody(version(third), 600));
        assertThat(ret.status()).isEqualTo(201);
        assertThat(ret.body().get("priorKm").asInt()).isEqualTo(9500);
        assertThat(ret.body().get("kmDriven").asInt()).isEqualTo(550);
    }

    @Test
    void leaseWithoutSwaps() throws Exception {
        Lease l = lease();
        clock.set("2027-08-15T10:00:00Z");

        Resp ret = postReturn(l.vehicleId(), returnBody(version(l.vehicleId()), 5000));

        assertThat(ret.status()).isEqualTo(201);
        assertThat(ret.body().get("priorKm").asInt()).isZero();
    }

    // ---- The replacement is like for like ----

    @Test
    void bandEdges() throws Exception {
        record Case(String price, boolean ok) {}
        for (Case c : List.of(new Case("21600.00", true), new Case("26400.00", true), new Case("21599.99", false),
                new Case("26400.01", false))) {
            Lease l = lease("24000.00", 12, START);
            String r = stock(c.price(), 100);
            long v = version(l.vehicleId());

            Resp s = swapNow(l, r, 500);

            if (c.ok()) {
                assertThat(s.status()).as(c.price()).isEqualTo(201);
            } else {
                assertThat(s.status()).as(c.price()).isEqualTo(422);
                assertThat(s.body().get("detail").asString()).as(c.price())
                        .isEqualTo("The replacement's list price must be between 21600.00 and 26400.00");
                assertErrorOn(s, "replacementVehicleId");
                assertNothingChanged(l, v, r);
            }
        }
    }

    @Test
    void bandOfAPriceWithCents() throws Exception {
        record Case(String price, boolean ok) {}
        for (Case c : List.of(new Case("21600.05", true), new Case("26400.05", true), new Case("21600.04", false),
                new Case("26400.06", false))) {
            Lease l = lease("24000.05", 12, START);
            String r = stock(c.price(), 100);
            long v = version(l.vehicleId());

            Resp s = swapNow(l, r, 500);

            if (c.ok()) {
                assertThat(s.status()).as(c.price()).isEqualTo(201);
            } else {
                assertThat(s.status()).as(c.price()).isEqualTo(422);
                assertThat(s.body().get("detail").asString()).as(c.price())
                        .isEqualTo("The replacement's list price must be between 21600.05 and 26400.05");
                assertNothingChanged(l, v, r);
            }
        }
    }

    @Test
    void bandAfterAnEarlierSwap() throws Exception {
        record Case(String price, boolean ok) {}
        for (Case c : List.of(new Case("21600.00", true), new Case("26400.00", true), new Case("26400.01", false),
                new Case("29000.00", false))) {
            Lease first = lease("24000.00", 12, START);
            String middle = stock("26400.00", 100);
            assertThat(swapNow(first, middle, 500).status()).isEqualTo(201);
            Lease l = new Lease(middle, first.contractId());
            String r = stock(c.price(), 100);
            long v = version(l.vehicleId());

            Resp s = swapNow(l, r, 600);

            if (c.ok()) {
                assertThat(s.status()).as(c.price() + " " + s.text()).isEqualTo(201);
            } else {
                assertThat(s.status()).as(c.price()).isEqualTo(422);
                assertThat(s.body().get("detail").asString()).as(c.price())
                        .isEqualTo("The replacement's list price must be between 21600.00 and 26400.00");
                assertErrorOn(s, "replacementVehicleId");
                assertThat(vehicle(l.vehicleId()).get("version").asLong()).isEqualTo(v);
                assertThat(status(r)).isEqualTo("IN_STOCK");
            }
        }
    }

    // ---- The replacement inherits the lease list price ----

    @Test
    void replacementTakesOverTheLeaseListPrice() throws Exception {
        Example e = workedExample();

        JsonNode neu = vehicle(e.replacement());
        assertThat(neu.has("leaseListPrice")).as("leaseListPrice field present").isTrue();
        assertThat(neu.get("leaseListPrice").asString()).isEqualTo("24000.00");
        JsonNode old = vehicle(e.leased().vehicleId());
        assertThat(old.has("leaseListPrice")).as("leaseListPrice field present").isTrue();
        assertThat(old.get("leaseListPrice").isNull()).isTrue();
    }

    @Test
    void replacementNotInStock() throws Exception {
        Lease l = lease();
        Lease other = lease("24000.00", 12, START);
        String inService = stock("24000.00", 100);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + inService + "/status",
                "{\"status\":\"IN_SERVICE\",\"version\":%d}".formatted(version(inService))).status()).isEqualTo(200);
        String sold = stock("24000.00", 100);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + sold + "/status",
                "{\"status\":\"SOLD\",\"version\":%d}".formatted(version(sold))).status()).isEqualTo(200);
        long v = version(l.vehicleId());

        for (String r : List.of(other.vehicleId(), inService, sold)) {
            long rv = version(r);
            String before = status(r);
            Resp s = swap(l.vehicleId(), swapBody(v, r, 500));
            assertThat(s.status()).as(before).isEqualTo(409);
            assertThat(s.body().get("detail").asString()).isEqualTo("The replacement vehicle is not in stock");
            assertThat(version(r)).isEqualTo(rv);
            assertThat(status(r)).isEqualTo(before);
        }
        assertNothingChanged(l, v, null);
    }

    @Test
    void unknownOrSameVehicle() throws Exception {
        Lease l = lease();
        long v = version(l.vehicleId());

        for (String r : List.of(UUID.randomUUID().toString(), l.vehicleId())) {
            Resp s = swap(l.vehicleId(), swapBody(v, r, 500));
            assertThat(s.status()).as(r).isEqualTo(422);
            assertErrorOn(s, "replacementVehicleId");
        }
        assertNothingChanged(l, v, null);
    }

    // ---- A swap is allowed only on an active lease ----

    @Test
    void beforeTheLeaseStart() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        clock.set("2026-12-31T22:30:00Z");
        long v = version(l.vehicleId());

        Resp s = swapNow(l, r, 500);

        assertThat(s.status()).isEqualTo(409);
        assertThat(s.body().get("detail").asString())
                .isEqualTo("The lease starts on 2027-01-01. A swap is possible from that day.");
        assertNothingChanged(l, v, r);
    }

    @Test
    void onTheLeaseStartDateInBerlin() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        clock.set("2026-12-31T23:30:00Z");

        Resp s = swapNow(l, r, 500);

        assertThat(s.status()).isEqualTo(201);
        assertThat(s.body().get("swapDate").asString()).isEqualTo("2027-01-01");
    }

    @Test
    void leaseStartUnknown() throws Exception {
        Lease l = lease("24000.00", 12, null);
        String r = stock("24000.00", 100);
        clock.set("2020-01-01T10:00:00Z");

        assertThat(swapNow(l, r, 500).status()).isEqualTo(201);
    }

    @Test
    void returnAlreadyRecorded() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        assertThat(postReturn(l.vehicleId(), returnBody(version(l.vehicleId()), 5000)).status()).isEqualTo(201);
        long v = version(l.vehicleId());

        Resp s = swap(l.vehicleId(), swapBody(v, r, 6000));

        assertThat(s.status()).isEqualTo(409);
        assertThat(s.body().get("detail").asString()).isEqualTo("A return is already recorded for this lease");
        assertThat(swaps(l.contractId())).isZero();
        assertThat(vehicle(r).get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(version(l.vehicleId())).isEqualTo(v);
    }

    @Test
    void vehicleNotLeased() throws Exception {
        String r = stock("24000.00", 100);
        String inStock = stock("24000.00", 100);
        String inService = stock("24000.00", 100);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + inService + "/status",
                "{\"status\":\"IN_SERVICE\",\"version\":%d}".formatted(version(inService))).status()).isEqualTo(200);
        String sold = stock("24000.00", 100);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + sold + "/status",
                "{\"status\":\"SOLD\",\"version\":%d}".formatted(version(sold))).status()).isEqualTo(200);
        Example e = workedExample();
        String swappedOut = e.leased().vehicleId();

        for (String id : List.of(inStock, inService, sold, swappedOut)) {
            long before = version(id);
            String st = status(id);
            assertThat(swap(id, swapBody(before, r, 9000)).status()).as(st).isEqualTo(409);
            assertThat(version(id)).isEqualTo(before);
            assertThat(status(id)).isEqualTo(st);
        }
        assertThat(vehicle(r).get("status").asString()).isEqualTo("IN_STOCK");
    }

    // ---- Swap input is validated ----

    @Test
    void malformedBody() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());
        String eleven = "[" + String.join(",", Collections.nCopies(11, damage("x", "10.00"))) + "]";
        record Case(String name, String json, String field, String echo) {}
        List<Case> cases = List.of(
                new Case("no version", "{\"replacementVehicleId\":\"%s\",\"odometerKm\":500,\"damages\":[]}".formatted(r),
                        "version", null),
                new Case("replacement abc", swapBody(v, "abc", 500), "replacementVehicleId", "abc"),
                new Case("replacement missing", "{\"version\":%d,\"odometerKm\":500,\"damages\":[]}".formatted(v),
                        "replacementVehicleId", null),
                new Case("damages null", "{\"version\":%d,\"replacementVehicleId\":\"%s\",\"odometerKm\":500,\"damages\":null}"
                        .formatted(v, r), "damages", null),
                new Case("amount 1e3", swapBody(v, r, 500, "[" + damage("x", "\"1e3\"") + "]"), "amount", "1e3"),
                new Case("amount 10.005", swapBody(v, r, 500, "[" + damage("x", "10.005") + "]"), "amount", "10.005"),
                new Case("11 lines", swapBody(v, r, 500, eleven), "damages", null),
                new Case("odometer -1", swapBody(v, r, -1), "odometerKm", null));
        for (Case c : cases) {
            Resp s = swap(l.vehicleId(), c.json());
            assertThat(s.status()).as(c.name()).isEqualTo(400);
            assertThat(s.body().get("errors").toString()).as(c.name()).contains(c.field());
            if (c.echo() != null) {
                assertThat(s.body().get("errors").toString() + s.body().path("detail").asString())
                        .as(c.name() + " echo").doesNotContain(c.echo());
            }
        }
        assertNothingChanged(l, v, r);
    }

    @Test
    void odometerBelowTheRecordedMileage() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        setMileage(l.vehicleId(), 7600);
        long v = version(l.vehicleId());

        Resp s = swap(l.vehicleId(), swapBody(v, r, 7599));

        assertThat(s.status()).isEqualTo(422);
        assertThat(s.body().get("detail").asString()).contains("7600").contains("7599");
        assertNothingChanged(l, v, r);
    }

    @Test
    void readingEqualToTheRecordedMileage() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        setMileage(l.vehicleId(), 7600);

        assertThat(swapNow(l, r, 7600).status()).isEqualTo(201);
    }

    /** Carried km 1,999,000 and handover 300: seeded by SQL, as no earlier swap exists in the test. */
    Lease leaseCarrying1999000() throws Exception {
        Lease l = lease("24000.00", 300, START);
        jdbc.update("update vehicle set lease_prior_km = 1999000, lease_start_km = 300 where id = ?::uuid", l.vehicleId());
        return l;
    }

    @Test
    void kmInLeaseAboveTheLimit() throws Exception {
        Lease l = leaseCarrying1999000();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());

        Resp s = swap(l.vehicleId(), swapBody(v, r, 1301));

        assertThat(s.status()).isEqualTo(422);
        assertThat(s.body().get("detail").asString()).isEqualTo("The lease would exceed 2000000 km");
        assertErrorOn(s, "odometerKm");
        assertNothingChanged(l, v, r);
    }

    @Test
    void kmInLeaseExactlyAtTheLimit() throws Exception {
        Lease l = leaseCarrying1999000();
        String r = stock("24000.00", 100);

        assertThat(swapNow(l, r, 1300).status()).isEqualTo(201);
    }

    // ---- Swap checks run in a fixed order ----

    @Test
    void staleVersionWinsOverABadReplacement() throws Exception {
        Lease l = lease();
        long v = version(l.vehicleId());

        Resp s = swap(l.vehicleId(), swapBody(v + 7, UUID.randomUUID().toString(), 500));

        assertThat(s.status()).isEqualTo(409);
        assertNothingChanged(l, v, null);
    }

    @Test
    void notInStockWinsOverThePriceBand() throws Exception {
        Lease l = lease();
        String sold = stock("90000.00", 100);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + sold + "/status",
                "{\"status\":\"SOLD\",\"version\":%d}".formatted(version(sold))).status()).isEqualTo(200);

        Resp s = swapNow(l, sold, 500);

        assertThat(s.status()).isEqualTo(409);
    }

    @Test
    void priceBandWinsOverALowReading() throws Exception {
        Lease l = lease();
        String r = stock("90000.00", 100);
        setMileage(l.vehicleId(), 7600);

        Resp s = swapNow(l, r, 7599);

        assertThat(s.status()).isEqualTo(422);
        assertErrorOn(s, "replacementVehicleId");
    }

    @Test
    void shapeIsCheckedBeforeTheVehicleExists() {
        Resp s = swap(UUID.randomUUID().toString(), swapBody(1, "abc", 500));

        assertThat(s.status()).isEqualTo(400);
    }

    @Test
    void unknownVehicleWinsOverABadVersion() {
        Resp s = swap(UUID.randomUUID().toString(), swapBody(99, UUID.randomUUID().toString(), 500));

        assertThat(s.status()).isEqualTo(404);
    }

    @Test
    void openReturnWinsOverTheStartDate() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        assertThat(postReturn(l.vehicleId(), returnBody(version(l.vehicleId()), 5000)).status()).isEqualTo(201);
        clock.set("2026-12-31T22:30:00Z");

        Resp s = swapNow(l, r, 6000);

        assertThat(s.status()).isEqualTo(409);
        assertThat(s.body().get("detail").asString()).doesNotContain("The lease starts on");
    }

    @Test
    void leaseStartWinsOverAnUnknownReplacement() throws Exception {
        Lease l = lease();
        clock.set("2026-12-31T22:30:00Z");

        Resp s = swapNow(l, UUID.randomUUID().toString(), 500);

        assertThat(s.status()).isEqualTo(409);
    }

    @Test
    void unknownReplacementWinsOverNotInStock() throws Exception {
        Lease l = lease();

        Resp s = swapNow(l, l.vehicleId(), 500);

        assertThat(s.status()).isEqualTo(422);
    }

    // ---- Concurrent swaps, returns and reserves ----

    <T> List<T> parallel(List<java.util.concurrent.Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> fs = new ArrayList<>();
            for (var t : tasks) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return t.call();
                }));
            }
            go.countDown();
            List<T> out = new ArrayList<>();
            for (Future<T> f : fs) out.add(f.get());
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void swapAndReturnAtTheSameTime() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());

        List<Resp> res = parallel(List.of(
                () -> swap(l.vehicleId(), swapBody(v, r, 5000)),
                () -> postReturn(l.vehicleId(), returnBody(v, 5000))));

        assertThat(res.stream().map(Resp::status).toList()).containsExactlyInAnyOrder(201, 409);
        long returns = jdbc.queryForObject("select count(*) from vehicle_return where vehicle_id = ?::uuid", Long.class,
                l.vehicleId());
        assertThat(swaps(l.contractId()) + returns).as("one swap or one return").isEqualTo(1);
        assertThat(swapEventsInOutbox(l.contractId()) + returnEventsInOutbox(l.contractId())).isEqualTo(1);
        if (res.get(0).status() == 201) assertThat(vehicle(r).get("status").asString()).isEqualTo("LEASED");
        else assertThat(vehicle(r).get("status").asString()).isEqualTo("IN_STOCK");
    }

    @Test
    void twoSwapsOfTheSameVehicle() throws Exception {
        Lease l = lease();
        String r1 = stock("24000.00", 100);
        String r2 = stock("24000.00", 100);
        long v = version(l.vehicleId());

        List<Resp> res = parallel(List.of(
                () -> swap(l.vehicleId(), swapBody(v, r1, 5000)),
                () -> swap(l.vehicleId(), swapBody(v, r2, 5000))));

        assertThat(res.stream().map(Resp::status).toList()).containsExactlyInAnyOrder(201, 409);
        assertThat(swaps(l.contractId())).isEqualTo(1);
        assertThat(swapEventsInOutbox(l.contractId())).isEqualTo(1);
        String loser = res.get(0).status() == 201 ? r2 : r1;
        assertThat(status(loser)).isEqualTo("IN_STOCK");
    }

    @Test
    void twoLeasesWantTheSameReplacement() throws Exception {
        Lease a = lease();
        Lease b = lease();
        String r = stock("24000.00", 100);
        long va = version(a.vehicleId());
        long vb = version(b.vehicleId());

        List<Resp> res = parallel(List.of(
                () -> swap(a.vehicleId(), swapBody(va, r, 5000)),
                () -> swap(b.vehicleId(), swapBody(vb, r, 5000))));

        assertThat(res.stream().map(Resp::status).toList()).containsExactlyInAnyOrder(201, 409);
        Resp loserResp = res.get(0).status() == 409 ? res.get(0) : res.get(1);
        assertThat(loserResp.body().get("detail").asString()).isEqualTo("The replacement vehicle is not in stock");
        Lease loser = res.get(0).status() == 409 ? a : b;
        long loserVersion = res.get(0).status() == 409 ? va : vb;
        assertNothingChanged(loser, loserVersion, null);
        Lease winner = loser == a ? b : a;
        assertThat(vehicle(r).get("contractId").asString()).isEqualTo(winner.contractId());
    }

    @Test
    void swapAndReserveRaceForTheReplacement() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        String other = UUID.randomUUID().toString();
        long v = version(l.vehicleId());

        List<Object> res = parallel(List.of(
                () -> swap(l.vehicleId(), swapBody(v, r, 5000)),
                () -> {
                    send(r, command("ReserveVehicle", other, r, null));
                    return null;
                }));

        Resp s = (Resp) res.get(0);
        if (s.status() == 201) {
            assertThat(awaitEvent(other, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
            assertThat(vehicle(r).get("contractId").asString()).isEqualTo(l.contractId());
        } else {
            assertThat(s.status()).isEqualTo(409);
            awaitEvent(other, "VehicleReserved");
            assertThat(vehicle(r).get("contractId").asString()).isEqualTo(other);
            assertThat(swaps(l.contractId())).isZero();
        }
        assertThat(eventsOf(other, "VehicleReserved").size() + eventsOf(other, "VehicleReservationRejected").size())
                .isEqualTo(1);
    }

    // ---- Read a swap ----

    @Test
    void readAfterRecording() throws Exception {
        Example e = workedExample();
        String id = e.swap().body().get("id").asString();

        Resp r = get("/api/fleet/swaps/" + id);

        assertThat(r.status()).isEqualTo(200);
        assertThat(fieldNames(r.body())).containsExactlyInAnyOrder("id", "contractId", "oldVehicleId", "newVehicleId",
                "swapDate", "startKm", "odometerKm", "kmDriven", "priorKm", "newStartKm", "damages", "damagesTotal",
                "oldVehicleStatus", "recordedBy", "recordedAt");
        assertThat(r.body()).isEqualTo(e.swap().body());
        assertThat(r.body().get("damages").get(0).get("amount").asString()).isEqualTo("420.00");
        assertThat(r.body().get("damagesTotal").asString()).isEqualTo("420.00");
        assertThat(r.body().get("recordedAt").isString()).isTrue();
    }

    @Test
    void unknownSwap() {
        for (String id : List.of("00000000-0000-0000-0000-00000000abcd", "not-a-uuid-4711")) {
            Resp r = get("/api/fleet/swaps/" + id);
            assertThat(r.status()).as(id).isEqualTo(404);
            assertThat(r.contentType()).contains("problem+json");
            assertThat(r.body().get("detail").asString()).isEqualTo("Swap not found");
            assertThat(r.text()).as(id).doesNotContain("abcd").doesNotContain("4711");
        }
    }

    // ---- Rejected input is not echoed ----

    @Test
    void listFilterThatDoesNotConvertIsNotEchoed() {
        for (String q : List.of("minListPrice", "status")) {
            String marker = "zq7marker91";
            Resp r = get("/api/fleet/vehicles?" + q + "=" + marker);
            assertThat(r.status()).as(q).isEqualTo(400);
            assertThat(r.text()).as(q).doesNotContain(marker);
        }
    }

    @Test
    void unknownVehicleSwapAndReturnDoNotEchoThePathId() {
        String id = UUID.randomUUID().toString();
        Resp s = swap(id, swapBody(1, UUID.randomUUID().toString(), 500));
        assertThat(s.status()).isEqualTo(404);
        assertThat(s.text()).as("swap").doesNotContain(id);
        Resp r = postReturn(id, returnBody(1, 500));
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.text()).as("return").doesNotContain(id);
    }

    // ---- Swap access by role ----

    @Test
    void salesCannotSwap() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());

        for (String token : List.of(TestJwt.token("sales", "sales"), TestJwt.token("acc", "accountant"))) {
            assertThat(postSwap(token, l.vehicleId(), swapBody(v, r, 500)).status()).isEqualTo(403);
            assertThat(postSwap(token, l.vehicleId(), "{\"odometerKm\":-1}").status()).isEqualTo(403);
        }
        assertNothingChanged(l, v, r);
    }

    @Test
    void adminSwaps() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);

        Resp s = postSwap(TestJwt.token("admin", "admin"), l.vehicleId(), swapBody(version(l.vehicleId()), r, 500));

        assertThat(s.status()).isEqualTo(201);
        assertThat(s.body().get("recordedBy").asString()).isEqualTo("admin");
    }

    @Test
    void whoReadsASwap() throws Exception {
        String path = "/api/fleet/swaps/" + workedExample().swap().body().get("id").asString();

        assertThat(call(TestJwt.token("fleet", "fleet-manager"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("admin", "admin"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("acc", "accountant"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("billing", "billing-service"), "GET", path, null).status()).isEqualTo(200);
        assertThat(call(TestJwt.token("sales", "sales"), "GET", path, null).status()).isEqualTo(403);
        assertThat(call(TestJwt.token("credit", "credit-officer"), "GET", path, null).status()).isEqualTo(403);
    }

    @Test
    void billingCannotSwap() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());
        String billing = TestJwt.token("billing", "billing-service");

        assertThat(postSwap(billing, l.vehicleId(), swapBody(v, r, 500)).status()).isEqualTo(403);
        assertThat(call(billing, "GET", "/api/fleet/vehicles/" + l.vehicleId(), null).status()).isEqualTo(403);
        assertNothingChanged(l, v, r);
    }

    @Test
    void noToken() throws Exception {
        Lease l = lease();
        String path = "/api/fleet/swaps/" + UUID.randomUUID();
        String body = swapBody(1, UUID.randomUUID().toString(), 500);

        assertThat(postSwap(null, l.vehicleId(), body).status()).isEqualTo(401);
        assertThat(postSwap(TestJwt.wrongKey("fleet", "fleet-manager"), l.vehicleId(), body).status()).isEqualTo(401);
        assertThat(call(null, "GET", path, null).status()).isEqualTo(401);
        assertThat(call(TestJwt.expired("fleet", "fleet-manager"), "GET", path, null).status()).isEqualTo(401);
    }

    @Test
    void tokenWithoutPreferredUsernameIsForbiddenBeforeValidation() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());
        String token = TestJwt.withoutUsername("fleet-manager");

        assertThat(postSwap(token, l.vehicleId(), swapBody(v, r, 500)).status()).isEqualTo(403);
        assertThat(postSwap(token, l.vehicleId(), "{\"odometerKm\":-1}").status()).isEqualTo(403);
        assertNothingChanged(l, v, r);
    }

    @Test
    void usernameOf256CharsIsForbidden() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());
        String token = TestJwt.token("u".repeat(256), "fleet-manager");

        assertThat(postSwap(token, l.vehicleId(), swapBody(v, r, 500)).status()).isEqualTo(403);
        assertNothingChanged(l, v, r);
    }

    @Test
    void errorBodiesAndLogsHoldNoDamageTextOrAmounts() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());
        String text = "SECRET-bumper-" + UUID.randomUUID();
        String lines = "[" + damage(text, "4321.09") + "]";
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
        try {
            List<Resp> failures = List.of(
                    postSwap(TestJwt.token("sales", "sales"), l.vehicleId(), swapBody(v, r, 5000, lines)),
                    swap(l.vehicleId(), swapBody(v + 5, r, 5000, lines)),
                    swap(l.vehicleId(), swapBody(v, r, 5000, "[" + damage(text, "4321.095") + "]")),
                    swap(UUID.randomUUID().toString(), swapBody(v, r, 5000, lines)),
                    swap(l.vehicleId(), swapBody(v, UUID.randomUUID().toString(), 5000, lines)));
            setMileage(l.vehicleId(), 9000);
            Resp low = swap(l.vehicleId(), swapBody(version(l.vehicleId()), r, 8000, lines));
            assertThat(low.status()).isEqualTo(422);
            Resp ok = swap(l.vehicleId(), swapBody(version(l.vehicleId()), r, 9500, lines));
            assertThat(ok.status()).isEqualTo(201);

            for (Resp f : failures) assertThat(exceptInstance(f)).doesNotContain(text).doesNotContain("4321");
            assertThat(exceptInstance(low)).doesNotContain(text).doesNotContain("4321");
            String all = String.join("\n", logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
            assertThat(all).doesNotContain(text).doesNotContain("4321.09");
        } finally {
            root.detachAppender(logs);
        }
    }

    // ---- Swap event ----

    @Test
    void eventFields() throws Exception {
        Example e = workedExample();
        String swapId = e.swap().body().get("id").asString();

        JsonNode event = awaitEvent(e.leased().contractId(), "VehicleSwapped");

        assertThat(fieldNames(event)).containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId",
                "vehicleId", "newVehicleId", "swapId", "newVin", "newMake", "newModel", "swapDate", "odometerKm",
                "newStartKm");
        assertThat(event.get("vehicleId").asString()).isEqualTo(e.leased().vehicleId());
        assertThat(event.get("newVehicleId").asString()).isEqualTo(e.replacement());
        assertThat(event.get("swapId").asString()).isEqualTo(swapId);
        assertThat(event.get("newVin").asString()).isEqualTo(vehicle(e.replacement()).get("vin").asString());
        assertThat(event.get("newMake").asString()).isEqualTo("Volkswagen");
        assertThat(event.get("newModel").asString()).isEqualTo("Golf");
        assertThat(event.get("swapDate").asString()).isEqualTo("2027-05-10");
        assertThat(event.get("odometerKm").asInt()).isEqualTo(7512);
        assertThat(event.get("newStartKm").asInt()).isEqualTo(300);
        assertThat(eventsOf(e.leased().contractId(), "VehicleSwapped")).hasSize(1);
        // Values, not the raw JSON: random ids and the event id can contain "420" by chance (a flake seen in CI).
        // The field list above already excludes damage text and amounts; this guards the values of the allowed fields.
        for (String field : fieldNames(event)) {
            assertThat(event.get(field).asString()).as(field).doesNotContain("Dented").isNotEqualTo("420.00")
                    .isNotEqualTo("420");
        }
        Path file = Path.of("../../docs/events/VehicleSwapped.json");
        assertThat(file).as("event catalog example").exists();
        assertThat(fieldNames(event)).isEqualTo(fieldNames(JSON.readTree(Files.readString(file))));
    }

    @Test
    void failedSwapPublishesNothing() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        String dear = stock("90000.00", 100);
        long v = version(l.vehicleId());

        assertThat(swap(l.vehicleId(), swapBody(v + 3, r, 500)).status()).isEqualTo(409);
        assertThat(swap(l.vehicleId(), swapBody(v, dear, 500)).status()).isEqualTo(422);

        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(eventsOf(l.contractId(), "VehicleSwapped")).isEmpty());
        assertThat(swapEventsInOutbox(l.contractId())).isZero();
    }
}
