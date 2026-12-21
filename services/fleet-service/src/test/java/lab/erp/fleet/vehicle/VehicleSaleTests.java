package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import lab.erp.messaging.OutboxWriter;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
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

/** Scenarios of "Sell a vehicle for a buyout" and "A sold vehicle shows its sale". Test names follow the scenarios. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class})
class VehicleSaleTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final Duration WAIT = Duration.ofSeconds(15);
    static final String SOLD_ON = "2030-12-10";
    static final Set<String> SALE_REPLIES = Set.of("VehicleSold", "VehicleSaleRejected");

    record Resp(int status, JsonNode body, String text) {}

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
        clock.set("2027-05-10T10:00:00Z");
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
            return new Resp(res.getStatusCode().value(), text.isBlank() ? null : JSON.readTree(text), text);
        });
    }

    String fleet() { return TestJwt.token("fleet", "fleet-manager"); }

    JsonNode vehicle(String id) {
        Resp r = call(fleet(), "GET", "/api/fleet/vehicles/" + id, null);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    long version(String id) { return vehicle(id).get("version").asLong(); }

    String status(String id) { return vehicle(id).get("status").asString(); }

    String stock(String price, int mileage) {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles",
                "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"%s\",\"mileageKm\":%d}"
                        .formatted(vin, price, mileage));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    static String command(UUID eventId, String type, String contractId, String vehicleId, String extra) {
        return ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"%s\",\"occurredAt\":\"2030-12-10T09:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"%s}").formatted(eventId, type, contractId, vehicleId,
                extra == null ? "" : "," + extra);
    }

    static String sellPayload(UUID eventId, String contractId, String vehicleId, String buyoutDate) {
        return command(eventId, "SellVehicle", contractId, vehicleId,
                buyoutDate == null ? null : "\"buyoutDate\":\"" + buyoutDate + "\"");
    }

    RecordMetadata send(String vehicleId, String payload) throws Exception {
        return producer.send(new ProducerRecord<>(COMMANDS, vehicleId, payload)).get();
    }

    UUID sell(String contractId, String vehicleId, String date) throws Exception {
        UUID id = UUID.randomUUID();
        send(vehicleId, sellPayload(id, contractId, vehicleId, date));
        return id;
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

    /** All VehicleSold and VehicleSaleRejected seen so far for the contract. */
    List<JsonNode> saleReplies(String contractId) {
        return events(contractId).stream().filter(n -> SALE_REPLIES.contains(n.get("type").asString())).toList();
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

    void awaitSold(String contractId) { awaitEvent(contractId, "VehicleSold"); }

    JsonNode awaitRejected(String contractId, String reason) {
        JsonNode e = awaitEvent(contractId, "VehicleSaleRejected");
        assertThat(e.get("reason").asString()).isEqualTo(reason);
        return e;
    }

    void assertNoSaleReplyFor(String contractId) {
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(saleReplies(contractId)).isEmpty());
    }

    Lease lease(String price, int mileage) throws Exception {
        String v = stock(price, mileage);
        String c = UUID.randomUUID().toString();
        send(v, command(UUID.randomUUID(), "ReserveVehicle", c, v, "\"startDate\":\"2027-01-01\""));
        awaitEvent(c, "VehicleReserved");
        return new Lease(v, c);
    }

    Lease lease() throws Exception { return lease("24000.00", 12); }

    void setMileage(String id, int km) {
        Resp r = call(fleet(), "POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":%d,\"version\":%d}".formatted(km, version(id)));
        assertThat(r.status()).isEqualTo(200);
    }

    Resp postReturn(String vehicleId, long version, int odometer) {
        return call(fleet(), "POST", "/api/fleet/vehicles/" + vehicleId + "/return",
                "{\"version\":%d,\"odometerKm\":%d,\"damages\":[]}".formatted(version, odometer));
    }

    Resp postSwap(String vehicleId, long version, String replacement, int odometer) {
        return call(fleet(), "POST", "/api/fleet/vehicles/" + vehicleId + "/swap",
                "{\"version\":%d,\"replacementVehicleId\":\"%s\",\"odometerKm\":%d,\"damages\":[]}".formatted(version,
                        replacement, odometer));
    }

    Resp postStatus(String id, String status, long version) {
        return call(fleet(), "POST", "/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"%s\",\"version\":%d}".formatted(status, version));
    }

    Map<String, Object> row(String id) {
        return jdbc.queryForMap("select status, contract_id, lease_start_date, lease_start_km, lease_prior_km,"
                + " lease_list_price, mileage_km, version, sold_contract_id, sold_on from vehicle where id = ?::uuid", id);
    }

    long outboxRows(String contractId, String type) {
        return jdbc.queryForObject("select count(*) from outbox where message_key = ? and payload like ?", Long.class,
                contractId, "%" + type + "%");
    }

    static Set<String> fieldNames(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.propertyNames().forEach(s::add);
        return s;
    }

    <T> List<T> parallel(List<Callable<T>> tasks) throws Exception {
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

    /** Sells the car to its contract on SOLD_ON and waits for VehicleSold. */
    Lease soldCar() throws Exception {
        Lease l = lease();
        sell(l.contractId(), l.vehicleId(), SOLD_ON);
        awaitSold(l.contractId());
        return l;
    }

    // ---- Sell a vehicle for a buyout ----

    @Test
    void leasedCarIsSold() throws Exception {
        Lease l = lease();
        setMileage(l.vehicleId(), 5000);
        long before = version(l.vehicleId());

        sell(l.contractId(), l.vehicleId(), SOLD_ON);

        JsonNode e = awaitEvent(l.contractId(), "VehicleSold");
        assertThat(e.get("vehicleId").asString()).isEqualTo(l.vehicleId());
        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("status").asString()).isEqualTo("SOLD");
        assertThat(v.get("contractId").isNull()).isTrue();
        assertThat(v.get("leaseStartDate").isNull()).isTrue();
        assertThat(v.get("leaseListPrice").isNull()).isTrue();
        assertThat(v.get("mileageKm").asInt()).isEqualTo(5000);
        assertThat(v.get("version").asLong()).isEqualTo(before + 1);
        Map<String, Object> r = row(l.vehicleId());
        assertThat(r.get("contract_id")).isNull();
        assertThat(r.get("lease_start_date")).isNull();
        assertThat(r.get("lease_start_km")).isNull();
        assertThat(r.get("lease_prior_km")).isNull();
        assertThat(r.get("lease_list_price")).isNull();
        assertThat(r.get("sold_contract_id").toString()).isEqualTo(l.contractId());
        assertThat(r.get("sold_on").toString()).isEqualTo(SOLD_ON);
        assertThat(eventsOf(l.contractId(), "VehicleSold")).hasSize(1);
        assertThat(eventsOf(l.contractId(), "VehicleSaleRejected")).isEmpty();
    }

    @Test
    void openReturn() throws Exception {
        Lease l = lease();
        Resp ret = postReturn(l.vehicleId(), version(l.vehicleId()), 5000);
        assertThat(ret.status()).isEqualTo(201);
        long before = version(l.vehicleId());

        sell(l.contractId(), l.vehicleId(), SOLD_ON);

        awaitRejected(l.contractId(), "RETURNED");
        JsonNode v = vehicle(l.vehicleId());
        assertThat(v.get("status").asString()).isEqualTo("LEASED");
        assertThat(v.get("contractId").asString()).isEqualTo(l.contractId());
        assertThat(v.get("returnId").isNull()).isFalse();
        assertThat(v.get("version").asLong()).isEqualTo(before);
        assertThat(row(l.vehicleId()).get("sold_contract_id")).isNull();
        assertThat(eventsOf(l.contractId(), "VehicleSold")).isEmpty();
    }

    @Test
    void swappedOutCar() throws Exception {
        String contract = UUID.randomUUID().toString();
        Lease replacement = lease();
        String inStock = stock("24000.00", 100);
        String inService = stock("24000.00", 100);
        assertThat(postStatus(inService, "IN_SERVICE", version(inService)).status()).isEqualTo(200);
        for (String old : List.of(inStock, inService)) {
            jdbc.update("insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id, swap_date, start_km,"
                    + " odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status, recorded_by, recorded_at)"
                    + " values (?, ?::uuid, ?::uuid, ?::uuid, date '2027-05-10', 12, 500, 0, 100, 0, ?, 'fleet', now())",
                    UUID.randomUUID(), contract, old, replacement.vehicleId(), old.equals(inStock) ? "IN_STOCK" : "IN_SERVICE");
        }
        long vStock = version(inStock);
        long vService = version(inService);

        sell(contract, inStock, SOLD_ON);
        sell(contract, inService, SOLD_ON);

        await().atMost(WAIT).untilAsserted(() -> assertThat(eventsOf(contract, "VehicleSaleRejected")).hasSize(2));
        assertThat(eventsOf(contract, "VehicleSaleRejected")).allMatch(e -> e.get("reason").asString().equals("NOT_HELD"));
        assertThat(eventsOf(contract, "VehicleSold")).isEmpty();
        assertThat(status(inStock)).isEqualTo("IN_STOCK");
        assertThat(version(inStock)).isEqualTo(vStock);
        assertThat(status(inService)).isEqualTo("IN_SERVICE");
        assertThat(version(inService)).isEqualTo(vService);
        assertThat(row(inStock).get("sold_contract_id")).isNull();
        assertThat(row(inService).get("sold_contract_id")).isNull();
    }

    @Test
    void anotherLeaseOrUnknownCar() throws Exception {
        Lease other = lease();
        String neverLeased = stock("24000.00", 100);
        String contract = UUID.randomUUID().toString();
        String unknown = UUID.randomUUID().toString();
        long before = version(other.vehicleId());

        sell(contract, other.vehicleId(), SOLD_ON);
        sell(contract, unknown, SOLD_ON);
        sell(contract, neverLeased, SOLD_ON);

        await().atMost(WAIT).untilAsserted(() -> assertThat(eventsOf(contract, "VehicleSaleRejected")).hasSize(3));
        List<JsonNode> rej = eventsOf(contract, "VehicleSaleRejected");
        assertThat(rej.stream().filter(e -> e.get("vehicleId").asString().equals(other.vehicleId())).findFirst()
                .orElseThrow().get("reason").asString()).isEqualTo("NOT_HELD");
        assertThat(rej.stream().filter(e -> e.get("vehicleId").asString().equals(unknown)).findFirst().orElseThrow()
                .get("reason").asString()).isEqualTo("NOT_FOUND");
        assertThat(rej.stream().filter(e -> e.get("vehicleId").asString().equals(neverLeased)).findFirst().orElseThrow()
                .get("reason").asString()).isEqualTo("NOT_HELD");
        assertThat(eventsOf(contract, "VehicleSold")).isEmpty();
        JsonNode v = vehicle(other.vehicleId());
        assertThat(v.get("status").asString()).isEqualTo("LEASED");
        assertThat(v.get("contractId").asString()).isEqualTo(other.contractId());
        assertThat(v.get("version").asLong()).isEqualTo(before);
        assertThat(status(neverLeased)).isEqualTo("IN_STOCK");
    }

    @Test
    void soldAgainForTheSameContract() throws Exception {
        Lease l = soldCar();
        long after = version(l.vehicleId());

        sell(l.contractId(), l.vehicleId(), "2031-02-02");

        await().atMost(WAIT).untilAsserted(() -> assertThat(eventsOf(l.contractId(), "VehicleSold")).hasSize(2));
        assertThat(version(l.vehicleId())).isEqualTo(after);
        assertThat(row(l.vehicleId()).get("sold_on").toString()).isEqualTo(SOLD_ON);
        assertThat(eventsOf(l.contractId(), "VehicleSaleRejected")).isEmpty();
    }

    @Test
    void saleRacesAReturn() throws Exception {
        Lease l = lease();
        long v = version(l.vehicleId());

        List<Object> res = parallel(List.of(
                () -> postReturn(l.vehicleId(), v, 5000),
                () -> {
                    sell(l.contractId(), l.vehicleId(), SOLD_ON);
                    return null;
                }));

        Resp ret = (Resp) res.get(0);
        await().atMost(WAIT).untilAsserted(() -> assertThat(saleReplies(l.contractId())).hasSize(1));
        JsonNode reply = saleReplies(l.contractId()).get(0);
        if (ret.status() == 201) {
            assertThat(reply.get("type").asString()).isEqualTo("VehicleSaleRejected");
            assertThat(reply.get("reason").asString()).isEqualTo("RETURNED");
            assertThat(status(l.vehicleId())).isEqualTo("LEASED");
            assertThat(vehicle(l.vehicleId()).get("returnId").isNull()).isFalse();
        } else {
            assertThat(ret.status()).isEqualTo(409);
            assertThat(reply.get("type").asString()).isEqualTo("VehicleSold");
            assertThat(status(l.vehicleId())).isEqualTo("SOLD");
        }
        assertThat(jdbc.queryForObject("select count(*) from vehicle_return where vehicle_id = ?::uuid", Long.class,
                l.vehicleId())).isEqualTo(ret.status() == 201 ? 1L : 0L);
    }

    @Test
    void saleRacesASwap() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long v = version(l.vehicleId());

        List<Object> res = parallel(List.of(
                () -> postSwap(l.vehicleId(), v, r, 5000),
                () -> {
                    sell(l.contractId(), l.vehicleId(), SOLD_ON);
                    return null;
                }));

        Resp swap = (Resp) res.get(0);
        await().atMost(WAIT).untilAsserted(() -> assertThat(saleReplies(l.contractId())).hasSize(1));
        JsonNode reply = saleReplies(l.contractId()).get(0);
        if (swap.status() == 201) {
            assertThat(reply.get("type").asString()).isEqualTo("VehicleSaleRejected");
            assertThat(reply.get("reason").asString()).isEqualTo("NOT_HELD");
            assertThat(status(l.vehicleId())).isNotEqualTo("SOLD");
            assertThat(status(r)).isEqualTo("LEASED");
        } else {
            assertThat(swap.status()).isEqualTo(409);
            assertThat(reply.get("type").asString()).isEqualTo("VehicleSold");
            assertThat(status(l.vehicleId())).isEqualTo("SOLD");
            assertThat(status(r)).isEqualTo("IN_STOCK");
        }
    }

    // ---- A sold vehicle shows its sale ----

    @Test
    void saleOnTheDetail() throws Exception {
        Lease l = soldCar();

        JsonNode v = vehicle(l.vehicleId());

        assertThat(v.get("status").asString()).isEqualTo("SOLD");
        assertThat(v.get("soldOn").asString()).isEqualTo(SOLD_ON);
        assertThat(v.get("contractId").isNull()).isTrue();
    }

    @Test
    void saleOnTheList() throws Exception {
        Lease l = soldCar();
        String viaStatus = stock("24000.00", 100);
        assertThat(postStatus(viaStatus, "SOLD", version(viaStatus)).status()).isEqualTo(200);

        Resp list = call(fleet(), "GET", "/api/fleet/vehicles?status=SOLD&size=100", null);

        assertThat(list.status()).isEqualTo(200);
        JsonNode sold = null;
        JsonNode plain = null;
        for (JsonNode item : list.body().get("items")) {
            if (item.get("id").asString().equals(l.vehicleId())) sold = item;
            if (item.get("id").asString().equals(viaStatus)) plain = item;
        }
        assertThat(sold).as("sold car in the list").isNotNull();
        assertThat(sold.get("soldOn").asString()).isEqualTo(SOLD_ON);
        assertThat(plain).as("car sold through the status API").isNotNull();
        assertThat(plain.path("soldOn").isNull() || plain.path("soldOn").isMissingNode()).isTrue();
    }

    @Test
    void soldThroughTheStatusApiHasNoSoldOn() {
        String id = stock("24000.00", 100);
        assertThat(postStatus(id, "SOLD", version(id)).status()).isEqualTo(200);

        JsonNode v = vehicle(id);

        assertThat(v.has("soldOn")).as("soldOn is part of the response").isTrue();
        assertThat(v.get("soldOn").isNull()).isTrue();
    }

    @Test
    void nothingMovesASoldCar() throws Exception {
        Lease l = lease();
        String r = stock("24000.00", 100);
        long beforeSale = version(l.vehicleId());
        sell(l.contractId(), l.vehicleId(), SOLD_ON);
        awaitSold(l.contractId());
        long v = version(l.vehicleId());
        long rv = version(r);

        assertThat(postStatus(l.vehicleId(), "IN_STOCK", v).status()).isEqualTo(409);
        assertThat(call(fleet(), "POST", "/api/fleet/vehicles/" + l.vehicleId() + "/mileage",
                "{\"mileageKm\":9000,\"version\":%d}".formatted(v)).status()).isEqualTo(409);
        assertThat(postReturn(l.vehicleId(), v, 9000).status()).as("return, current version").isEqualTo(409);
        assertThat(postReturn(l.vehicleId(), beforeSale, 9000).status()).as("return, version before the sale")
                .isEqualTo(409);
        assertThat(postSwap(l.vehicleId(), v, r, 9000).status()).as("swap, current version").isEqualTo(409);
        assertThat(postSwap(l.vehicleId(), beforeSale, r, 9000).status()).as("swap, version before the sale")
                .isEqualTo(409);

        assertThat(status(l.vehicleId())).isEqualTo("SOLD");
        assertThat(version(l.vehicleId())).isEqualTo(v);
        assertThat(vehicle(l.vehicleId()).get("mileageKm").asInt()).isEqualTo(12);
        assertThat(status(r)).isEqualTo("IN_STOCK");
        assertThat(version(r)).isEqualTo(rv);
    }

    // ---- Fleet events and outbox ----

    @Test
    void eventFieldsOfTheSaleReplies() throws Exception {
        Lease l = soldCar();
        Lease held = lease();
        sell(UUID.randomUUID().toString(), held.vehicleId(), SOLD_ON); // NOT_HELD

        JsonNode sold = eventsOf(l.contractId(), "VehicleSold").get(0);
        await().atMost(WAIT).untilAsserted(() -> assertThat(allRejected(held)).isNotEmpty());
        JsonNode rej = allRejected(held).get(0);

        assertThat(fieldNames(sold)).containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId");
        assertThat(fieldNames(rej)).containsExactlyInAnyOrder("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId",
                "reason");
        assertThat(sold.get("vehicleId").asString()).isEqualTo(l.vehicleId());
        assertThat(sold.toString() + rej).doesNotContainIgnoringCase("amount").doesNotContainIgnoringCase("price")
                .doesNotContainIgnoringCase("km").doesNotContain("TST");
        assertThat(fieldNames(sold)).isEqualTo(catalog("VehicleSold"));
        assertThat(fieldNames(rej)).isEqualTo(catalog("VehicleSaleRejected"));
    }

    /** Rejections for the vehicle of {@code held}, whatever contract asked (the test sent a random one). */
    List<JsonNode> allRejected(Lease held) {
        consumer.poll(Duration.ofMillis(200)).forEach(received::add);
        List<JsonNode> out = new ArrayList<>();
        for (var rec : received) {
            JsonNode n = JSON.readTree(rec.value());
            if ("VehicleSaleRejected".equals(n.path("type").asString())
                    && held.vehicleId().equals(n.path("vehicleId").asString())) out.add(n);
        }
        return out;
    }

    static Set<String> catalog(String type) throws Exception {
        Path file = Path.of("../../docs/events/" + type + ".json");
        assertThat(file).as("event catalog example").exists();
        return fieldNames(JSON.readTree(Files.readString(file)));
    }

    @Test
    void rollbackLeavesNoReply() throws Exception {
        Lease l = lease();
        long before = version(l.vehicleId());
        // append() is MANDATORY-transactional, so the stubbing call needs a transaction too
        tx.executeWithoutResult(t -> doThrow(new IllegalStateException("forced outbox failure")).when(outboxWriter)
                .append(any(), any(), eq("VehicleSold"), any()));

        sell(l.contractId(), l.vehicleId(), SOLD_ON);

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            assertThat(saleReplies(l.contractId())).isEmpty();
            assertThat(outboxRows(l.contractId(), "VehicleSold")).isZero();
            JsonNode v = vehicle(l.vehicleId());
            assertThat(v.get("status").asString()).isEqualTo("LEASED");
            assertThat(v.get("version").asLong()).isEqualTo(before);
        });

        // the rolled-back command left nothing behind: once the outbox works, a sale goes through from the same state
        tx.executeWithoutResult(t -> doCallRealMethod().when(outboxWriter).append(any(), any(), eq("VehicleSold"), any()));
        sell(l.contractId(), l.vehicleId(), SOLD_ON);
        awaitSold(l.contractId());
        assertThat(status(l.vehicleId())).isEqualTo("SOLD");
        assertThat(version(l.vehicleId())).isEqualTo(before + 1);
    }

    // ---- Duplicate commands ----

    @Test
    void sameSellVehicleTwice() throws Exception {
        Lease l = lease();
        long before = version(l.vehicleId());
        String payload = sellPayload(UUID.randomUUID(), l.contractId(), l.vehicleId(), SOLD_ON);

        send(l.vehicleId(), payload);
        send(l.vehicleId(), payload);

        awaitSold(l.contractId());
        await().during(Duration.ofSeconds(2)).atMost(WAIT).untilAsserted(
                () -> assertThat(eventsOf(l.contractId(), "VehicleSold")).hasSize(1));
        assertThat(version(l.vehicleId())).isEqualTo(before + 1);
        assertThat(outboxRows(l.contractId(), "VehicleSold")).isEqualTo(1);
        assertThat(saleReplies(l.contractId())).hasSize(1);
    }

    @Test
    void malformedSellVehicle() throws Exception {
        Lease l = lease();
        long before = version(l.vehicleId());
        String m1 = "leak-no-date-" + UUID.randomUUID();
        String m2 = "leak-bad-date-" + UUID.randomUUID();
        String m3 = "leak-old-date-" + UUID.randomUUID();
        String m4 = "leak-far-date-" + UUID.randomUUID();
        String m5 = "leak-null-date-" + UUID.randomUUID();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
        try {
            // One key: handled in order, so the valid command at the end proves the bad ones were skipped.
            List<RecordMetadata> bad = new ArrayList<>();
            bad.add(send(l.vehicleId(), command(UUID.randomUUID(), "SellVehicle", l.contractId(), l.vehicleId(),
                    "\"note\":\"" + m1 + "\"")));
            bad.add(send(l.vehicleId(), command(UUID.randomUUID(), "SellVehicle", l.contractId(), l.vehicleId(),
                    "\"buyoutDate\":\"10.12.2030\",\"note\":\"" + m2 + "\"")));
            bad.add(send(l.vehicleId(), command(UUID.randomUUID(), "SellVehicle", l.contractId(), l.vehicleId(),
                    "\"buyoutDate\":\"1969-12-31\",\"note\":\"" + m3 + "\"")));
            bad.add(send(l.vehicleId(), command(UUID.randomUUID(), "SellVehicle", l.contractId(), l.vehicleId(),
                    "\"buyoutDate\":\"2201-01-01\",\"note\":\"" + m4 + "\"")));
            bad.add(send(l.vehicleId(), command(UUID.randomUUID(), "SellVehicle", l.contractId(), l.vehicleId(),
                    "\"buyoutDate\":null,\"note\":\"" + m5 + "\"")));
            assertThat(status(l.vehicleId())).as("nothing sold before the valid command").isEqualTo("LEASED");
            send(l.vehicleId(), sellPayload(UUID.randomUUID(), l.contractId(), l.vehicleId(), SOLD_ON));

            awaitSold(l.contractId());

            assertThat(saleReplies(l.contractId())).hasSize(1);
            assertThat(version(l.vehicleId())).isEqualTo(before + 1);
            List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            String all = String.join("\n", lines);
            assertThat(all).doesNotContain(m1, m2, m3, m4, m5).doesNotContain("10.12.2030").doesNotContain("1969-12-31")
                    .doesNotContain("2201-01-01");
            List<String> warnLines = logs.list.stream()
                    .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).map(ILoggingEvent::getFormattedMessage)
                    .toList();
            for (RecordMetadata m : bad) {
                Pattern position = Pattern.compile(
                        Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?![0-9])");
                assertThat(warnLines).as("WARN/ERROR line for " + m).anyMatch(s -> position.matcher(s).find());
            }
        } finally {
            root.detachAppender(logs);
        }
    }
}
