package lab.erp.fleet.vehicle;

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
import java.util.concurrent.ThreadLocalRandom;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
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
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios of the fleet-vehicles requirements for ReserveVehicle, ReleaseVehicle, duplicates and the outbox. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class})
class VehicleReservationTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final Duration WAIT = Duration.ofSeconds(30);

    record Resp(int status, JsonNode body) {}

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
        clock.set("2026-06-15T10:00:00Z");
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

    Resp call(String method, String path, String json) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path)
                .header("Authorization", "Bearer " + TestJwt.token("fleet", "fleet-manager"));
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            return new Resp(res.getStatusCode().value(), text.isBlank() ? null : JSON.readTree(text));
        });
    }

    String registerVehicle() { return registerVehicle("28990.00"); }

    String registerVehicle(String price) {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        Resp r = call("POST", "/api/fleet/vehicles",
                "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":%s,\"mileageKm\":12}"
                        .formatted(vin, price));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    JsonNode vehicle(String id) {
        Resp r = call("GET", "/api/fleet/vehicles/" + id, null);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    Resp move(String id, String status, long version) {
        return call("POST", "/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"%s\",\"version\":%d}".formatted(status, version));
    }

    static String command(String type, UUID eventId, String contractId, String vehicleId) {
        return ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"%s\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(eventId, type, contractId, vehicleId);
    }

    RecordMetadata send(String vehicleKey, String payload) throws Exception {
        return producer.send(new ProducerRecord<>(COMMANDS, vehicleKey, payload)).get();
    }

    static void assertLogsPosition(List<String> lines, RecordMetadata m) {
        assertThat(lines).as("log line for " + m).anyMatch(l -> l.contains(m.topic())
                && l.matches("(?s).*\\b" + m.partition() + "\\b.*") && l.matches("(?s).*\\b" + m.offset() + "\\b.*"));
    }

    /** Sends a command with a fresh eventId, keyed by vehicleId, and returns the eventId. */
    UUID send(String type, String contractId, String vehicleId) throws Exception {
        UUID eventId = UUID.randomUUID();
        send(vehicleId, command(type, eventId, contractId, vehicleId));
        return eventId;
    }

    /** All replies seen so far for the contract (polls the test consumer); also checks the key is the contract id. */
    List<JsonNode> replies(String contractId) {
        consumer.poll(Duration.ofMillis(200)).forEach(received::add);
        List<JsonNode> out = new ArrayList<>();
        for (var rec : received) {
            JsonNode n = JSON.readTree(rec.value());
            if (contractId.equals(n.path("contractId").asString())) {
                assertThat(rec.key()).as("reply key").isEqualTo(contractId);
                out.add(n);
            }
        }
        return out;
    }

    JsonNode awaitReply(String contractId, String type) {
        List<JsonNode> hit = new ArrayList<>();
        await().atMost(WAIT).untilAsserted(() -> {
            hit.clear();
            replies(contractId).stream().filter(n -> type.equals(n.get("type").asString())).forEach(hit::add);
            assertThat(hit).as("%s for %s", type, contractId).isNotEmpty();
        });
        return hit.get(0);
    }

    void awaitStatus(String vehicleId, String status) {
        await().atMost(WAIT).untilAsserted(
                () -> assertThat(vehicle(vehicleId).get("status").asString()).isEqualTo(status));
    }

    String reserve(String vehicleId, String contractId) throws Exception {
        send("ReserveVehicle", contractId, vehicleId);
        awaitReply(contractId, "VehicleReserved");
        return contractId;
    }

    // ---- Reserve a vehicle for a contract ----

    @Test
    void reserveAnInStockVehicle() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        send("ReserveVehicle", c, v);

        JsonNode reply = awaitReply(c, "VehicleReserved");
        assertThat(reply.get("vehicleId").asString()).isEqualTo(v);
        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(c);
    }

    @Test
    void sameContractReservesAgain() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserve(v, c);
        long version = vehicle(v).get("version").asLong();

        send("ReserveVehicle", c, v);

        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(2));
        assertThat(replies(c)).allSatisfy(n -> assertThat(n.get("type").asString()).isEqualTo("VehicleReserved"));
        JsonNode veh = vehicle(v);
        assertThat(veh.get("version").asLong()).isEqualTo(version);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(c);
    }

    @Test
    void vehicleLeasedForAnotherContractIsNotInStock() throws Exception {
        String v = registerVehicle();
        String holder = UUID.randomUUID().toString();
        reserve(v, holder);
        String other = UUID.randomUUID().toString();

        send("ReserveVehicle", other, v);

        assertThat(awaitReply(other, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
        assertThat(vehicle(v).get("contractId").asString()).isEqualTo(holder);
        assertThat(vehicle(v).get("status").asString()).isEqualTo("LEASED");
    }

    @Test
    void vehicleInServiceIsNotInStock() throws Exception {
        String v = registerVehicle();
        assertThat(move(v, "IN_SERVICE", 0).status()).isEqualTo(200);
        String c = UUID.randomUUID().toString();

        send("ReserveVehicle", c, v);

        assertThat(awaitReply(c, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
        assertThat(vehicle(v).get("status").asString()).isEqualTo("IN_SERVICE");
    }

    @Test
    void soldVehicleIsNotInStock() throws Exception {
        String v = registerVehicle();
        assertThat(move(v, "SOLD", 0).status()).isEqualTo(200);
        String c = UUID.randomUUID().toString();

        send("ReserveVehicle", c, v);

        assertThat(awaitReply(c, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
        assertThat(vehicle(v).get("status").asString()).isEqualTo("SOLD");
    }

    @Test
    void unknownVehicle() throws Exception {
        String v = UUID.randomUUID().toString();
        String c = UUID.randomUUID().toString();

        send("ReserveVehicle", c, v);

        assertThat(awaitReply(c, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_FOUND");
    }

    @Test
    void twoContractsWantTheSameVehicle() throws Exception {
        String v = registerVehicle();
        String c1 = UUID.randomUUID().toString();
        String c2 = UUID.randomUUID().toString();

        send("ReserveVehicle", c1, v);
        send("ReserveVehicle", c2, v);

        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c1)).hasSize(1));
        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c2)).hasSize(1));
        List<String> types = List.of(replies(c1).get(0).get("type").asString(), replies(c2).get(0).get("type").asString());
        assertThat(types).containsExactlyInAnyOrder("VehicleReserved", "VehicleReservationRejected");
        String winner = types.get(0).equals("VehicleReserved") ? c1 : c2;
        assertThat(vehicle(v).get("contractId").asString()).isEqualTo(winner);
    }

    @Test
    void movedToServiceBeforeTheReserve() throws Exception {
        String v = registerVehicle();
        assertThat(move(v, "IN_SERVICE", 0).status()).isEqualTo(200);
        String c = UUID.randomUUID().toString();

        send("ReserveVehicle", c, v);

        assertThat(awaitReply(c, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("IN_SERVICE");
        assertThat(veh.get("contractId").isNull()).isTrue();
    }

    @Test
    void manualMoveAfterTheReserve() throws Exception {
        String v = registerVehicle();
        long versionBefore = vehicle(v).get("version").asLong();
        String c = UUID.randomUUID().toString();
        reserve(v, c);

        Resp r = move(v, "IN_SERVICE", versionBefore);

        assertThat(r.status()).isEqualTo(409);
        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(c);
    }

    @Test
    void apiCannotMoveALeasedVehicleEvenWithTheCurrentVersion() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserve(v, c);
        long version = vehicle(v).get("version").asLong();

        for (String target : List.of("IN_STOCK", "IN_SERVICE", "SOLD")) {
            assertThat(move(v, target, version).status()).as(target).isEqualTo(409);
        }
        assertThat(vehicle(v).get("status").asString()).isEqualTo("LEASED");
    }

    @Test
    void vehicleResponseShowsTheHolderOrNull() throws Exception {
        String v = registerVehicle();
        JsonNode fresh = vehicle(v);
        assertThat(fresh.has("contractId")).as("contractId field present").isTrue();
        assertThat(fresh.get("contractId").isNull()).isTrue();

        String c = UUID.randomUUID().toString();
        reserve(v, c);
        Resp list = call("GET", "/api/fleet/vehicles/" + v, null);
        assertThat(list.body().get("contractId").asString()).isEqualTo(c);
    }

    // ---- Release a vehicle ----

    @Test
    void releaseByTheHolder() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserve(v, c);

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_STOCK");
        assertThat(vehicle(v).get("contractId").isNull()).isTrue();
    }

    @Test
    void releaseByAnotherContract() throws Exception {
        String v = registerVehicle();
        String holder = UUID.randomUUID().toString();
        reserve(v, holder);
        long version = vehicle(v).get("version").asLong();

        send("ReleaseVehicle", UUID.randomUUID().toString(), v);
        // Same key, same partition: once this later command is rejected, the release has been handled.
        String probe = UUID.randomUUID().toString();
        send("ReserveVehicle", probe, v);
        awaitReply(probe, "VehicleReservationRejected");

        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(holder);
        assertThat(veh.get("version").asLong()).isEqualTo(version);
    }

    // ---- Duplicate commands ----

    @Test
    void sameCommandTwice() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        String payload = command("ReserveVehicle", UUID.randomUUID(), c, v);

        send(v, payload);
        send(v, payload);
        // Sentinel on the same key: handled after both copies.
        String probe = UUID.randomUUID().toString();
        send("ReserveVehicle", probe, v);
        awaitReply(probe, "VehicleReservationRejected");

        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(replies(c)).hasSize(1));
        assertThat(vehicle(v).get("version").asLong()).isEqualTo(1);
        assertThat(vehicle(v).get("contractId").asString()).isEqualTo(c);
    }

    @Test
    void malformedMessage() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        String m1 = "leak-unknown-type-" + UUID.randomUUID();
        String m2 = "leak-missing-vehicle-" + UUID.randomUUID();
        String m3 = "leak-bad-uuid-" + UUID.randomUUID();
        String m4 = "leak-missing-event-" + UUID.randomUUID();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
        try {
            // All on one key, so they are handled in order before the valid command.
            List<RecordMetadata> bad = new ArrayList<>();
            bad.add(send(v, "{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"Frobnicate\",\"contractId\":\"%s\",\"vehicleId\":\"%s\",\"note\":\"%s\"}"
                    .formatted(UUID.randomUUID(), c, v, m1)));
            bad.add(send(v, "{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"ReserveVehicle\",\"contractId\":\"%s\",\"note\":\"%s\"}"
                    .formatted(UUID.randomUUID(), c, m2)));
            bad.add(send(v, "{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"ReserveVehicle\",\"contractId\":\"not-a-uuid\",\"vehicleId\":\"%s\",\"note\":\"%s\"}"
                    .formatted(UUID.randomUUID(), v, m3)));
            bad.add(send(v, "{\"type\":\"ReserveVehicle\",\"contractId\":\"%s\",\"vehicleId\":\"%s\",\"note\":\"%s\"}"
                    .formatted(c, v, m4)));
            send("ReserveVehicle", c, v);

            awaitReply(c, "VehicleReserved");

            assertThat(replies(c)).hasSize(1);
            String all = String.join("\n", logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
            assertThat(all).doesNotContain(m1, m2, m3, m4);
            List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            bad.forEach(m -> assertLogsPosition(lines, m));
        } finally {
            root.detachAppender(logs);
        }
    }

    // ---- Fleet events and outbox ----

    @Test
    void eventFields() throws Exception {
        String v = registerVehicle();
        String c1 = UUID.randomUUID().toString();
        String c2 = UUID.randomUUID().toString();
        send("ReserveVehicle", c1, v);
        send("ReserveVehicle", c2, v);

        JsonNode reserved = null;
        JsonNode rejected = null;
        for (String c : List.of(c1, c2)) {
            await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(1));
        }
        for (String c : List.of(c1, c2)) {
            JsonNode n = replies(c).get(0);
            if (n.get("type").asString().equals("VehicleReserved")) reserved = n; else rejected = n;
        }
        assertThat(fieldNames(reserved)).isEqualTo(catalogFields("VehicleReserved"));
        assertThat(fieldNames(rejected)).isEqualTo(catalogFields("VehicleReservationRejected"));
    }

    static Set<String> fieldNames(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.propertyNames().forEach(s::add);
        return s;
    }

    static Set<String> catalogFields(String type) throws Exception {
        Path file = Path.of("../../docs/events/" + type + ".json");
        assertThat(file).as("event catalog example").exists();
        return fieldNames(JSON.readTree(Files.readString(file)));
    }

    @Test
    void brokerUnavailable() throws Exception {
        // A row the producer cannot send (record larger than max.request.size) stands in for an unreachable
        // broker: the relay must keep it unsent and retry, then publish once the row can be sent.
        UUID eventId = UUID.randomUUID();
        String c = UUID.randomUUID().toString();
        String v = UUID.randomUUID().toString();
        String good = ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"VehicleReserved\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(eventId, c, v);
        String tooBig = good.substring(0, good.length() - 1) + ",\"pad\":\"" + "x".repeat(2_000_000) + "\"}";
        jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at) values (?, ?, ?, ?, now())",
                eventId, EVENTS, c, tooBig);
        try {
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(sentAt(eventId)).as("sent_at while unsendable").isNull();
                assertThat(replies(c)).isEmpty();
            });

            jdbc.update("update outbox set payload = ? where event_id = ?", good, eventId);

            await().atMost(WAIT).untilAsserted(() -> assertThat(sentAt(eventId)).isNotNull());
            assertThat(awaitReply(c, "VehicleReserved").get("eventId").asString()).isEqualTo(eventId.toString());
        } finally {
            jdbc.update("delete from outbox where event_id = ?", eventId);
        }
    }

    @Test
    void confirmedPrefixOnly() throws Exception {
        // Three unsent rows on one key, the middle one unsendable: only the first is sent and marked; the middle
        // and the later row stay unsent and are retried, then all go out in order once the middle one is fixed.
        String c = UUID.randomUUID().toString();
        String v = UUID.randomUUID().toString();
        UUID first = UUID.randomUUID();
        UUID middle = UUID.randomUUID();
        UUID last = UUID.randomUUID();
        String tooBig = null;
        String midGood = null;
        for (UUID id : List.of(first, middle, last)) {
            String good = ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"VehicleReserved\",\"occurredAt\":\"2026-12-15T10:00:00Z\","
                    + "\"contractId\":\"%s\",\"vehicleId\":\"%s\"}").formatted(id, c, v);
            String payload = good;
            if (id == middle) {
                midGood = good;
                tooBig = good.substring(0, good.length() - 1) + ",\"pad\":\"" + "x".repeat(2_000_000) + "\"}";
                payload = tooBig;
            }
            jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at) values (?, ?, ?, ?, now())",
                    id, EVENTS, c, payload);
        }
        try {
            await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).as("first published").isNotEmpty());
            await().atMost(WAIT).untilAsserted(() -> assertThat(sentAt(first)).as("first sent_at").isNotNull());
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(sentAt(middle)).as("middle sent_at").isNull();
                assertThat(sentAt(last)).as("last sent_at").isNull();
                assertThat(replies(c)).extracting(n -> n.get("eventId").asString()).containsExactly(first.toString());
            });

            jdbc.update("update outbox set payload = ? where event_id = ?", midGood, middle);

            await().atMost(WAIT).untilAsserted(() -> {
                assertThat(sentAt(middle)).as("middle sent_at fixed").isNotNull();
                assertThat(sentAt(last)).as("last sent_at fixed").isNotNull();
            });
            await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).extracting(n -> n.get("eventId").asString())
                    .containsExactly(first.toString(), middle.toString(), last.toString()));
        } finally {
            jdbc.update("delete from outbox where event_id in (?, ?, ?)", first, middle, last);
        }
    }

    @Test
    void transientFailureIsRetriedInOrder() throws Exception {
        // The handler's write is blocked for over 3 s by a row lock, then the lock is released: the first command
        // is applied exactly once, and the later message on the same key is handled only after it.
        String v = registerVehicle();
        String c1 = UUID.randomUUID().toString();
        String c2 = UUID.randomUUID().toString();
        java.util.concurrent.CompletableFuture<Void> lock = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<Void> locked = new java.util.concurrent.CompletableFuture<>();
        Thread holder = new Thread(() -> jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) con -> {
            con.setAutoCommit(false);
            try (var st = con.createStatement()) {
                st.execute("select 1 from vehicle where id = '%s'::uuid for update".formatted(v));
                locked.complete(null);
                Thread.sleep(3500);
            } catch (Exception e) {
                locked.completeExceptionally(e);
            } finally {
                con.commit();
                con.setAutoCommit(true);
                lock.complete(null);
            }
            return null;
        }));
        holder.start();
        locked.get(10, java.util.concurrent.TimeUnit.SECONDS);
        send("ReserveVehicle", c1, v);
        send("ReserveVehicle", c2, v);
        lock.get(10, java.util.concurrent.TimeUnit.SECONDS);

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(replies(c1)).hasSize(1);
            assertThat(replies(c2)).hasSize(1);
        });
        assertThat(replies(c1).get(0).get("type").asString()).isEqualTo("VehicleReserved");
        assertThat(replies(c2).get(0).get("type").asString()).isEqualTo("VehicleReservationRejected");
        assertThat(jdbc.queryForObject("select count(*) from outbox where payload like ?", Long.class,
                "%" + c1 + "%")).isEqualTo(1);
        assertThat(vehicle(v).get("contractId").asString()).isEqualTo(c1);
        assertThat(vehicle(v).get("version").asLong()).isEqualTo(1);
    }

    Object sentAt(UUID eventId) {
        return jdbc.queryForObject("select sent_at from outbox where event_id = ?", Object.class, eventId);
    }

    @Test
    void rollbackLeavesNoReply() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        // The reserve updates the vehicle row; this deferred trigger fails the commit, after the reply was written.
        String trigger = "fail_reserve_" + v.replace("-", "");
        jdbc.execute("create or replace function fail_reserve() returns trigger language plpgsql as "
                + "$$ begin raise exception 'forced rollback'; end $$");
        jdbc.execute("create constraint trigger %s after update on vehicle deferrable initially deferred "
                .formatted(trigger) + "for each row when (new.id = '%s'::uuid) execute function fail_reserve()".formatted(v));
        try {
            send("ReserveVehicle", c, v);

            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                assertThat(jdbc.queryForObject("select count(*) from outbox where payload like ?", Long.class,
                        "%" + c + "%")).as("outbox rows").isZero();
                assertThat(replies(c)).isEmpty();
                assertThat(vehicle(v).get("status").asString()).isEqualTo("IN_STOCK");
            });
        } finally {
            jdbc.execute("drop trigger " + trigger + " on vehicle");
        }

        // The failed command is retried on fresh state and now succeeds exactly once.
        awaitReply(c, "VehicleReserved");
        assertThat(vehicle(v).get("contractId").asString()).isEqualTo(c);
    }

    // ---- Reserve records the lease start; release completes a return ----

    static String commandWithStart(UUID eventId, String type, String contractId, String vehicleId, String startDate) {
        String base = command(type, eventId, contractId, vehicleId);
        return base.substring(0, base.length() - 1) + ",\"startDate\":\"" + startDate + "\"}";
    }

    String reserveWithStart(String vehicleId, String contractId, String startDate) throws Exception {
        send(vehicleId, commandWithStart(UUID.randomUUID(), "ReserveVehicle", contractId, vehicleId, startDate));
        awaitReply(contractId, "VehicleReserved");
        return contractId;
    }

    Resp record(String vehicleId, int odometer) {
        return call("POST", "/api/fleet/vehicles/" + vehicleId + "/return",
                "{\"version\":%d,\"odometerKm\":%d,\"damages\":[]}".formatted(
                        vehicle(vehicleId).get("version").asLong(), odometer));
    }

    void setMileage(String id, int km) {
        Resp r = call("POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":%d,\"version\":%d}".formatted(km, vehicle(id).get("version").asLong()));
        assertThat(r.status()).isEqualTo(200);
    }

    Resp recordDamaged(String vehicleId, int odometer) {
        return call("POST", "/api/fleet/vehicles/" + vehicleId + "/return",
                ("{\"version\":%d,\"odometerKm\":%d,\"damages\":[{\"description\":\"Scratch\",\"amount\":350.00},"
                        + "{\"description\":\"Windscreen\",\"amount\":420.55}]}").formatted(
                        vehicle(vehicleId).get("version").asLong(), odometer));
    }

    /** Stands in for the swap endpoint (task 2.2b): `from` goes back to stock, `to` is leased by the contract. */
    void swapBySql(String contractId, String from, String to, String fromStatus, int priorKm) {
        java.math.BigDecimal leasePrice = jdbc.queryForObject(
                "select lease_list_price from vehicle where id = ?::uuid", java.math.BigDecimal.class, from);
        jdbc.update("update vehicle set status = ?, contract_id = null, lease_start_date = null, lease_start_km = null,"
                + " lease_prior_km = null, lease_list_price = null where id = ?::uuid", fromStatus, from);
        jdbc.update("update vehicle set status = 'LEASED', contract_id = ?::uuid, lease_start_date = date '2026-06-01',"
                + " lease_start_km = mileage_km, lease_prior_km = ?, lease_list_price = ? where id = ?::uuid",
                contractId, priorKm, leasePrice, to);
        jdbc.update("insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id, swap_date, start_km,"
                + " odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status, recorded_by, recorded_at)"
                + " values (?, ?::uuid, ?::uuid, ?::uuid, date '2026-06-10', 12, 7512, ?, 12, 0, ?, 'fleet', now())",
                UUID.randomUUID(), contractId, from, to, Math.max(priorKm - 7500, 0), fromStatus);
    }

    JsonNode returnOf(String id) {
        Resp r = call("GET", "/api/fleet/returns/" + id, null);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    @Test
    void leaseStartAndHandoverMileage() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();

        reserveWithStart(v, c, "2026-06-01");

        assertThat(vehicle(v).get("leaseStartDate").asString()).isEqualTo("2026-06-01");
        Resp r = record(v, 5000);
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("startKm").asInt()).isEqualTo(12);
    }

    @Test
    void commandWithoutAStartDate() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();

        send("ReserveVehicle", c, v);

        awaitReply(c, "VehicleReserved");
        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.has("leaseStartDate")).as("leaseStartDate field present").isTrue();
        assertThat(veh.get("leaseStartDate").isNull()).isTrue();
    }

    @Test
    void repeatedReserveKeepsTheHandover() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        setMileage(v, 500);

        send(v, commandWithStart(UUID.randomUUID(), "ReserveVehicle", c, v, "2026-06-10"));
        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(2));

        assertThat(vehicle(v).get("leaseStartDate").asString()).isEqualTo("2026-06-01");
        assertThat(record(v, 5000).body().get("startKm").asInt()).isEqualTo(12);
    }

    @Test
    void kmBetweenReserveAndStartCountAsDriven() throws Exception {
        clock.set("2027-07-01T10:00:00Z");
        String v = registerVehicle();
        reserveWithStart(v, UUID.randomUUID().toString(), "2027-08-01");
        setMileage(v, 60);
        clock.set("2027-08-15T10:00:00Z");

        Resp r = record(v, 1060);

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("startKm").asInt()).isEqualTo(12);
        assertThat(r.body().get("kmDriven").asInt()).isEqualTo(1048);
    }

    @Test
    void releaseClearsTheLeaseStart() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_STOCK");
        JsonNode veh = vehicle(v);
        assertThat(veh.get("contractId").isNull()).isTrue();
        assertThat(veh.get("leaseStartDate").isNull()).isTrue();
    }

    @Test
    void releaseAfterAReturn() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        Resp rec = recordDamaged(v, 11262);
        assertThat(rec.status()).isEqualTo(201);
        String returnId = rec.body().get("id").asString();

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_SERVICE");
        JsonNode veh = vehicle(v);
        assertThat(veh.get("contractId").isNull()).isTrue();
        assertThat(veh.get("mileageKm").asInt()).isEqualTo(11262);
        assertThat(veh.get("returnId").isNull()).isTrue();
        JsonNode ret = returnOf(returnId);
        assertThat(ret.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(ret.get("completedAt").isString()).isTrue();
    }

    @Test
    void releaseAfterAReturnWithoutDamages() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        String returnId = record(v, 11262).body().get("id").asString();

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_STOCK");
        assertThat(vehicle(v).get("contractId").isNull()).isTrue();
        await().atMost(WAIT).untilAsserted(
                () -> assertThat(returnOf(returnId).get("status").asString()).isEqualTo("COMPLETED"));
    }

    @Test
    void backInStockAfterTheWorkshop() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        assertThat(recordDamaged(v, 11262).status()).isEqualTo(201);
        send("ReleaseVehicle", c, v);
        awaitStatus(v, "IN_SERVICE");

        Resp r = move(v, "IN_STOCK", vehicle(v).get("version").asLong());

        assertThat(r.status()).isEqualTo(200);
        assertThat(vehicle(v).get("status").asString()).isEqualTo("IN_STOCK");
        reserve(v, UUID.randomUUID().toString());
        assertThat(vehicle(v).get("status").asString()).isEqualTo("LEASED");
    }

    @Test
    void releaseByAnotherContractKeepsTheOpenReturn() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        String returnId = record(v, 11262).body().get("id").asString();
        long version = vehicle(v).get("version").asLong();

        send("ReleaseVehicle", UUID.randomUUID().toString(), v);
        String probe = UUID.randomUUID().toString();
        send("ReserveVehicle", probe, v);
        awaitReply(probe, "VehicleReservationRejected");

        JsonNode veh = vehicle(v);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("returnId").asString()).isEqualTo(returnId);
        assertThat(veh.get("version").asLong()).isEqualTo(version);
        assertThat(returnOf(returnId).get("status").asString()).isEqualTo("RECORDED");
    }

    @Test
    void sameReleaseTwiceAfterADamagedReturn() throws Exception {
        sameReleaseTwice(true);
    }

    @Test
    void sameReleaseTwice() throws Exception {
        sameReleaseTwice(false);
    }

    void sameReleaseTwice(boolean damaged) throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        String returnId = (damaged ? recordDamaged(v, 11262) : record(v, 11262)).body().get("id").asString();
        String payload = command("ReleaseVehicle", UUID.randomUUID(), c, v);

        send(v, payload);
        send(v, payload);

        awaitStatus(v, damaged ? "IN_SERVICE" : "IN_STOCK");
        await().atMost(WAIT).untilAsserted(
                () -> assertThat(returnOf(returnId).get("status").asString()).isEqualTo("COMPLETED"));
        String completedAt = returnOf(returnId).get("completedAt").asString();
        long version = vehicle(v).get("version").asLong();
        await().during(Duration.ofSeconds(2)).atMost(WAIT).untilAsserted(() -> {
            assertThat(returnOf(returnId).get("completedAt").asString()).isEqualTo(completedAt);
            assertThat(vehicle(v).get("version").asLong()).isEqualTo(version);
        });
    }

    @Test
    void malformedStartDate() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        String marker = "leak-bad-start-" + UUID.randomUUID();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(logs);
        try {
            send(v, commandWithStart(UUID.randomUUID(), "ReserveVehicle", c, v, "01.01.2027").replace("}", ",\"note\":\"" + marker + "\"}"));
            send("ReserveVehicle", c, v);

            awaitReply(c, "VehicleReserved");

            await().during(Duration.ofSeconds(2)).atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(1));
            String all = String.join("\n", logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
            assertThat(all).doesNotContain(marker).doesNotContain("01.01.2027");
        } finally {
            root.detachAppender(logs);
        }
    }

    @Test
    void leasedAgainAfterAReturn() throws Exception {
        String v = registerVehicle();
        String c1 = UUID.randomUUID().toString();
        reserveWithStart(v, c1, "2026-06-01");
        assertThat(record(v, 11262).status()).isEqualTo(201);
        send("ReleaseVehicle", c1, v);
        awaitStatus(v, "IN_STOCK");

        String c2 = UUID.randomUUID().toString();
        reserveWithStart(v, c2, "2026-06-10");
        Resp second = record(v, 12000);

        assertThat(second.status()).isEqualTo(201);
        assertThat(second.body().get("startKm").asInt()).isEqualTo(11262);
        assertThat(second.body().get("contractId").asString()).isEqualTo(c2);
    }

    @Test
    void reserveWithAPathologicalStartDateIsSkipped() throws Exception {
        String key = registerVehicle();
        String carrier = registerVehicle();
        String validVehicle = key;
        String[] dates = {"+999999999-12-31", "-999999999-01-01", "+6000000-01-01"};
        String[] contracts = new String[dates.length];
        for (int i = 0; i < dates.length; i++) {
            contracts[i] = UUID.randomUUID().toString();
            // keyed by `key` so all of them share the partition with the valid command that follows
            send(key, commandWithStart(UUID.randomUUID(), "ReserveVehicle", contracts[i], carrier, dates[i]));
        }
        String good = UUID.randomUUID().toString();
        send(key, commandWithStart(UUID.randomUUID(), "ReserveVehicle", good, validVehicle, "2027-01-01"));

        awaitReply(good, "VehicleReserved");

        assertThat(vehicle(carrier).get("status").asString()).isEqualTo("IN_STOCK");
        for (String c : contracts) assertThat(replies(c)).as("replies for " + c).isEmpty();
    }

    // ---- carried km, swapped-out vehicles (vehicle-swap, fleet-vehicles) ----

    @Test
    void reserveStartsWithNoCarriedKm() throws Exception {
        String v = registerVehicle();

        reserveWithStart(v, UUID.randomUUID().toString(), "2026-06-01");

        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?::uuid", Integer.class, v)).isZero();
    }

    @Test
    void releaseOfAReplacementClearsCarriedKm() throws Exception {
        String v = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        jdbc.update("update vehicle set lease_prior_km = 7500 where id = ?::uuid", v);

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_STOCK");
        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?::uuid", Integer.class, v)).isNull();
    }

    @Test
    void leasedAgainAfterASwap() throws Exception {
        String v = registerVehicle();
        String c1 = UUID.randomUUID().toString();
        reserveWithStart(v, c1, "2026-06-01");
        jdbc.update("update vehicle set lease_prior_km = 7500 where id = ?::uuid", v);
        send("ReleaseVehicle", c1, v);
        awaitStatus(v, "IN_STOCK");

        reserveWithStart(v, UUID.randomUUID().toString(), "2026-06-10");
        Resp ret = record(v, 12000);

        assertThat(ret.status()).isEqualTo(201);
        assertThat(ret.body().get("priorKm").asInt()).isZero();
    }

    @Test
    void returnAfterASwapShowsThePriorKm() throws Exception {
        String v1 = registerVehicle();
        String v2 = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_SERVICE", 7500);

        Resp ret = record(v2, 4300);

        assertThat(ret.status()).isEqualTo(201);
        assertThat(ret.body().get("priorKm").asInt()).isEqualTo(7500);
        assertThat(ret.body().get("startKm").asInt()).isEqualTo(12);
        assertThat(ret.body().get("kmDriven").asInt()).isEqualTo(4288);
    }

    @Test
    void lateReserveAfterASwap() throws Exception {
        String v1 = registerVehicle();
        String v2 = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_STOCK", 7500);
        long version = vehicle(v1).get("version").asLong();

        send("ReserveVehicle", c, v1);

        assertThat(awaitReply(c, "VehicleReservationRejected").get("reason").asString()).isEqualTo("NOT_IN_STOCK");
        JsonNode veh = vehicle(v1);
        assertThat(veh.get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(veh.get("contractId").isNull()).isTrue();
        assertThat(veh.get("version").asLong()).isEqualTo(version);
    }

    @Test
    void swappedBackToTheFirstVehicle() throws Exception {
        String v1 = registerVehicle();
        String v2 = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_STOCK", 7500);
        swapBySql(c, v2, v1, "IN_STOCK", 7600);
        long version = vehicle(v1).get("version").asLong();
        int before = replies(c).size();

        send("ReserveVehicle", c, v1);

        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(before + 1));
        JsonNode last = replies(c).get(before);
        assertThat(last.get("type").asString()).isEqualTo("VehicleReserved");
        assertThat(last.get("vehicleId").asString()).isEqualTo(v1);
        JsonNode veh = vehicle(v1);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(c);
        assertThat(veh.get("version").asLong()).isEqualTo(version);
    }

    @Test
    void anotherContractMayLeaseTheOldVehicle() throws Exception {
        String v1 = registerVehicle();
        String v2 = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_STOCK", 7500);
        String d = UUID.randomUUID().toString();

        send("ReserveVehicle", d, v1);

        assertThat(awaitReply(d, "VehicleReserved").get("vehicleId").asString()).isEqualTo(v1);
        JsonNode veh = vehicle(v1);
        assertThat(veh.get("status").asString()).isEqualTo("LEASED");
        assertThat(veh.get("contractId").asString()).isEqualTo(d);
    }

    @Test
    void releaseOfASwappedOutVehicle() throws Exception {
        String v1 = registerVehicle();
        String v2 = registerVehicle();
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_SERVICE", 7500);
        long v1Version = vehicle(v1).get("version").asLong();
        long v2Version = vehicle(v2).get("version").asLong();

        send("ReleaseVehicle", c, v1);
        // Same key, same partition: once this later command is rejected (V1 is IN_SERVICE), the release was handled.
        String probe = UUID.randomUUID().toString();
        send("ReserveVehicle", probe, v1);
        awaitReply(probe, "VehicleReservationRejected");

        JsonNode a = vehicle(v1);
        assertThat(a.get("status").asString()).isEqualTo("IN_SERVICE");
        assertThat(a.get("version").asLong()).isEqualTo(v1Version);
        JsonNode b = vehicle(v2);
        assertThat(b.get("status").asString()).isEqualTo("LEASED");
        assertThat(b.get("contractId").asString()).isEqualTo(c);
        assertThat(b.get("version").asLong()).isEqualTo(v2Version);
    }

    // ---- lease list price (fleet-vehicles) ----

    String leaseListPrice(String id) {
        JsonNode v = vehicle(id);
        assertThat(v.has("leaseListPrice")).as("leaseListPrice field present").isTrue();
        return v.get("leaseListPrice").isNull() ? null : v.get("leaseListPrice").asString();
    }

    @Test
    void reserveSetsTheLeaseListPrice() throws Exception {
        String v = registerVehicle("24000.05");

        reserve(v, UUID.randomUUID().toString());

        assertThat(vehicle(v).get("status").asString()).isEqualTo("LEASED");
        assertThat(leaseListPrice(v)).isEqualTo("24000.05");
    }

    @Test
    void repeatedReserveKeepsIt() throws Exception {
        String v1 = registerVehicle("24000.00");
        String v2 = registerVehicle("25500.00");
        String c = UUID.randomUUID().toString();
        reserveWithStart(v1, c, "2026-06-01");
        swapBySql(c, v1, v2, "IN_STOCK", 7500);
        long version = vehicle(v2).get("version").asLong();

        send("ReserveVehicle", c, v2);
        await().atMost(WAIT).untilAsserted(() -> assertThat(replies(c)).hasSize(2));

        assertThat(leaseListPrice(v2)).isEqualTo("24000.00");
        assertThat(vehicle(v2).get("version").asLong()).isEqualTo(version);
    }

    @Test
    void releaseClearsTheLeaseListPrice() throws Exception {
        String v = registerVehicle("24000.05");
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_STOCK");
        assertThat(leaseListPrice(v)).isNull();
    }

    @Test
    void releaseWithAnOpenReturnClearsTheLeaseListPrice() throws Exception {
        String v = registerVehicle("24000.05");
        String c = UUID.randomUUID().toString();
        reserveWithStart(v, c, "2026-06-01");
        assertThat(recordDamaged(v, 11262).status()).isEqualTo(201);

        send("ReleaseVehicle", c, v);

        awaitStatus(v, "IN_SERVICE");
        assertThat(leaseListPrice(v)).isNull();
    }

    @Test
    void notLeasedHasNoLeaseListPrice() throws Exception {
        String stock = registerVehicle();
        String service = registerVehicle();
        String sold = registerVehicle();
        assertThat(move(service, "IN_SERVICE", 0).status()).isEqualTo(200);
        assertThat(move(sold, "SOLD", 0).status()).isEqualTo(200);

        assertThat(leaseListPrice(stock)).isNull();
        assertThat(leaseListPrice(service)).isNull();
        assertThat(leaseListPrice(sold)).isNull();
    }
}
