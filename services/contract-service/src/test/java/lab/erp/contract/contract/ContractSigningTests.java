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
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
 * Contract-signing saga scenarios (specs/contracts). Test names map to scenario names.
 *
 * <p>Clock: Europe/Berlin, "today" is 2026-12-15 (see SettableClockConfig); tests move it with
 * {@code SettableClockConfig.CLOCK.setDate(..)}. Start dates are set directly in the DB after prepare.
 *
 * <p>Contract API additions: POST /api/contracts/{id}/sign {version} -> 202 + contract; response fields
 * {@code signedBy}, {@code signedAt} (top level); status SIGNING | SIGNED | CANCELLED.
 *
 * <p>Kafka (design D4): the test consumer reads {@code fleet.vehicle-commands} (key = vehicleId); the test producer
 * writes {@code fleet.vehicle-events} (key = contractId). Outbox table (D5): {@code outbox(seq, event_id, topic,
 * message_key, payload, created_at, sent_at)}. Event catalog: docs/events/{ReserveVehicle,ReleaseVehicle}.json.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class ContractSigningTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final String GONE = "The vehicle is no longer available";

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

    /** Stores an approved application with its customer in the stub; returns the application id. */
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
    final List<Msg> commands = new CopyOnWriteArrayList<>();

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
        consumer.subscribe(List.of(COMMANDS));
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
                    commands.add(new Msg(r.key(), r.value(), j));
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

    Resp get(String id) { return call("GET", "/api/contracts/" + id, null, sales()); }

    Resp signAs(String id, String json, String token) {
        return call("POST", "/api/contracts/" + id + "/sign", json, token);
    }

    Resp sign(String id, long version) { return signAs(id, "{\"version\":" + version + "}", sales()); }

    Resp cancel(String id, long version) {
        return call("POST", "/api/contracts/" + id + "/cancel",
                "{\"version\":%d,\"reason\":\"Customer changed the car\"}".formatted(version), sales());
    }

    /** Prepares a draft starting on {@code startDate} (set directly in the DB). */
    JsonNode draft(String startDate) {
        String app = approvedApp(UUID.randomUUID().toString());
        Resp r = call("POST", "/api/contracts",
                "{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(app), sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        String id = r.body().get("id").asString();
        jdbc.update("update contract set start_date = ?::date where id = ?::uuid", startDate, id);
        return get(id).body(); // re-read: startDate changed after prepare
    }

    String vehicleOf(JsonNode c) { return c.get("vehicle").get("id").asString(); }

    String status(String id) { return get(id).body().get("status").asString(); }

    long version(String id) { return get(id).body().get("version").asLong(); }

    /** Draft starting 2026-12-20, signed; returns the SIGNING contract. */
    JsonNode signing() {
        JsonNode d = draft("2026-12-20");
        Resp r = sign(d.get("id").asString(), d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        return r.body();
    }

    void reply(String type, String eventId, String contractId, String vehicleId) {
        String reason = type.equals("VehicleReservationRejected") ? ",\"reason\":\"NOT_IN_STOCK\"" : "";
        send("""
                {"tenantId":"acme","eventId":"%s","type":"%s","occurredAt":"2026-12-15T10:00:00Z","contractId":"%s","vehicleId":"%s"%s}"""
                .formatted(eventId, type, contractId, vehicleId, reason), contractId);
    }

    void reply(String type, JsonNode c) {
        reply(type, UUID.randomUUID().toString(), c.get("id").asString(), vehicleOf(c));
    }

    RecordMetadata send(String payload, String key) {
        try {
            return producer.send(new ProducerRecord<>(EVENTS, key, payload)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void awaitStatus(String id, String expected) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(status(id)).isEqualTo(expected));
    }

    /** SIGNING contract that Fleet confirmed. */
    JsonNode signed(String startDate) {
        JsonNode d = draft(startDate);
        Resp r = sign(d.get("id").asString(), d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        JsonNode s = r.body();
        reply("VehicleReserved", s);
        awaitStatus(s.get("id").asString(), "SIGNED");
        return s;
    }

    List<Msg> commandsOf(String contractId, String type) {
        return commands.stream().filter(m -> m.json() != null
                && contractId.equals(m.json().path("contractId").asString())
                && type.equals(m.json().path("type").asString())).toList();
    }

    void awaitCommands(String contractId, String type, int n) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(commandsOf(contractId, type)).hasSize(n));
    }

    /** Lets the relay run a few ticks, then asserts nothing was written or published for the contract. */
    void assertNoCommands(String contractId) {
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outboxRows(contractId)).isZero();
            assertThat(commands.stream().filter(m -> m.raw().contains(contractId))).isEmpty();
        });
    }

    int outboxRows(String contractId) {
        return jdbc.queryForObject("select count(*) from outbox where payload::json->>'contractId' = ?",
                Integer.class, contractId);
    }

    /** Holds the contract's status and version stable for two seconds. */
    void assertStays(String id, String status, long version) {
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            JsonNode c = get(id).body();
            assertThat(c.get("status").asString()).isEqualTo(status);
            assertThat(c.get("version").asLong()).isEqualTo(version);
        });
    }

    // ---- Sign a contract ----

    @Test
    void signADraft() {
        JsonNode d = draft("2026-12-20");
        String id = d.get("id").asString();
        Resp r = sign(id, d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        JsonNode c = r.body();
        assertThat(c.get("status").asString()).isEqualTo("SIGNING");
        assertThat(c.get("signedBy").asString()).isEqualTo("sales");
        assertThat(Instant.parse(c.get("signedAt").asString())).isEqualTo(Instant.parse("2026-12-15T09:00:00Z"));
        for (String f : List.of("termMonths", "downPayment", "residualValue", "monthlyPayment", "totalPayments",
                "totalInterest", "startDate", "schedule")) {
            assertThat(get(id).body().get(f)).as(f).isEqualTo(d.get(f));
        }
        awaitCommands(id, "ReserveVehicle", 1);
        assertThat(commandsOf(id, "ReserveVehicle").get(0).key()).isEqualTo(vehicleOf(d));
    }

    @Test
    void staleVersion() {
        JsonNode d = draft("2026-12-20");
        String id = d.get("id").asString();
        assertThat(sign(id, d.get("version").asLong() + 5).status()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("DRAFT");
        assertThat(version(id)).isEqualTo(d.get("version").asLong());
        assertNoCommands(id);
    }

    @Test
    void notADraft() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        awaitCommands(id, "ReserveVehicle", 1);
        // a second sign of the same draft, now SIGNING
        assertThat(sign(id, s.get("version").asLong()).status()).isEqualTo(409);

        reply("VehicleReserved", s);
        awaitStatus(id, "SIGNED");
        assertThat(sign(id, version(id)).status()).isEqualTo(409);

        JsonNode cancelled = draft("2026-12-20");
        String cid = cancelled.get("id").asString();
        assertThat(cancel(cid, cancelled.get("version").asLong()).status()).isEqualTo(200);
        assertThat(sign(cid, version(cid)).status()).isEqualTo(409);

        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(commandsOf(id, "ReserveVehicle")).hasSize(1);
            assertThat(outboxRows(cid)).isZero();
        });
    }

    @Test
    void unknownContract() {
        assertThat(sign(UUID.randomUUID().toString(), 0).status()).isEqualTo(404);
    }

    @Test
    void missingVersion() {
        JsonNode d = draft("2026-12-20");
        Resp r = signAs(d.get("id").asString(), "{}", sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        assertThat(r.raw()).contains("\"version\"");
        assertThat(status(d.get("id").asString())).isEqualTo("DRAFT");
        // 422 comes before 404
        assertThat(signAs(UUID.randomUUID().toString(), "{}", sales()).status()).isEqualTo(422);
    }

    @Test
    void startDateTodayAndBeforeToday() {
        JsonNode today = draft("2026-12-15");
        JsonNode past = draft("2026-12-14");
        Resp ok = sign(today.get("id").asString(), today.get("version").asLong());
        assertThat(ok.status()).as(ok.raw()).isEqualTo(202);
        assertThat(ok.body().get("status").asString()).isEqualTo("SIGNING");
        assertThat(sign(past.get("id").asString(), past.get("version").asLong()).status()).isEqualTo(409);
        assertThat(status(past.get("id").asString())).isEqualTo("DRAFT");
    }

    @Test
    void saveFails() {
        JsonNode d = draft("2026-12-20");
        String id = d.get("id").asString();
        jdbc.execute("create table test_fail_vehicle (vehicle_id text primary key)");
        jdbc.execute("""
                create function test_fail_outbox() returns trigger language plpgsql as $$
                begin
                  if exists (select 1 from test_fail_vehicle where vehicle_id = new.message_key) then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger test_fail_outbox_trg before insert on outbox "
                + "for each row execute function test_fail_outbox()");
        try {
            jdbc.update("insert into test_fail_vehicle values (?)", vehicleOf(d));
            Resp r = sign(id, d.get("version").asLong());
            assertThat(r.status()).as(r.raw()).isNotEqualTo(202);
            assertThat(status(id)).isEqualTo("DRAFT");
            assertThat(version(id)).isEqualTo(d.get("version").asLong());
            assertThat(get(id).body().path("signedBy").isNull() || get(id).body().path("signedBy").isMissingNode())
                    .isTrue();
            assertNoCommands(id);
        } finally {
            jdbc.execute("drop trigger if exists test_fail_outbox_trg on outbox");
            jdbc.execute("drop function if exists test_fail_outbox()");
            jdbc.execute("drop table if exists test_fail_vehicle");
        }
    }

    // ---- Reservation outcome ----

    @Test
    void vehicleReserved() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        reply("VehicleReserved", s);
        awaitStatus(id, "SIGNED");
        JsonNode c = get(id).body();
        assertThat(c.get("version").asLong()).isEqualTo(s.get("version").asLong() + 1);
        for (String f : List.of("termMonths", "downPayment", "residualValue", "monthlyPayment", "totalPayments",
                "totalInterest", "schedule")) {
            assertThat(c.get(f)).as(f).isEqualTo(get(id).body().get(f));
        }
    }

    @Test
    void reservedAfterTheStartDate() {
        JsonNode d = draft("2026-12-15");
        Resp sr = sign(d.get("id").asString(), d.get("version").asLong());
        assertThat(sr.status()).as(sr.raw()).isEqualTo(202);
        JsonNode s = sr.body();
        assertThat(s.get("status").asString()).isEqualTo("SIGNING");
        SettableClockConfig.CLOCK.setDate("2026-12-16");
        reply("VehicleReserved", s);
        awaitStatus(s.get("id").asString(), "SIGNED");
    }

    @Test
    void vehicleNoLongerAvailable() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        reply("VehicleReservationRejected", s);
        awaitStatus(id, "CANCELLED");
        JsonNode c = get(id).body();
        assertThat(c.get("cancellation").get("cancelledBy").asString()).isEqualTo("system");
        assertThat(c.get("cancellation").get("reason").asString()).isEqualTo(GONE);
        assertThat(c.get("signedBy").asString()).isEqualTo("sales");
        assertThat(c.get("signedAt").asString()).isNotBlank();
        // the application can take a new draft
        String app = c.get("applicationId").asString();
        Resp again = call("POST", "/api/contracts",
                "{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(app), sales());
        assertThat(again.status()).as(again.raw()).isEqualTo(201);
    }

    @Test
    void replyForAnotherVehicle() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        long version = s.get("version").asLong();
        String other = UUID.randomUUID().toString();
        int outbox = outboxRows(id); // the ReserveVehicle row written by sign
        reply("VehicleReserved", UUID.randomUUID().toString(), id, other);
        assertStays(id, "SIGNING", version);
        reply("VehicleReservationRejected", UUID.randomUUID().toString(), id, other);
        assertStays(id, "SIGNING", version);
        assertThat(outboxRows(id)).isEqualTo(outbox);
        assertThat(commandsOf(id, "ReleaseVehicle")).isEmpty();
    }

    // ---- Duplicate and late replies ----

    @Test
    void duplicateReply() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        String event = UUID.randomUUID().toString();
        reply("VehicleReserved", event, id, vehicleOf(s));
        reply("VehicleReserved", event, id, vehicleOf(s));
        awaitStatus(id, "SIGNED");
        assertStays(id, "SIGNED", s.get("version").asLong() + 1);
    }

    @Test
    void reservedAfterCancel() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        assertThat(cancel(id, s.get("version").asLong()).status()).isEqualTo(200);
        awaitCommands(id, "ReleaseVehicle", 1); // from the cancel
        reply("VehicleReserved", s);
        awaitCommands(id, "ReleaseVehicle", 2); // compensation
        assertThat(status(id)).isEqualTo("CANCELLED");
        assertThat(commandsOf(id, "ReleaseVehicle")).allSatisfy(m -> assertThat(m.key()).isEqualTo(vehicleOf(s)));
    }

    @Test
    void rejectedForASettledContract() {
        JsonNode d = draft("2026-12-20");
        String cancelledId = d.get("id").asString();
        assertThat(cancel(cancelledId, d.get("version").asLong()).status()).isEqualTo(200);
        long cancelledVersion = version(cancelledId);
        reply("VehicleReservationRejected", d);

        JsonNode signed = signed("2026-12-20");
        String signedId = signed.get("id").asString();
        long signedVersion = version(signedId);
        reply("VehicleReservationRejected", signed);

        assertStays(cancelledId, "CANCELLED", cancelledVersion);
        assertThat(get(cancelledId).body().get("cancellation").get("cancelledBy").asString()).isEqualTo("sales");
        assertStays(signedId, "SIGNED", signedVersion);
        assertNoCommands(cancelledId);
        assertThat(commandsOf(signedId, "ReleaseVehicle")).isEmpty();
    }

    @Test
    void replyRacesACancel() {
        // case 1: cancel committed, then the reply arrives
        JsonNode first = signing();
        String firstId = first.get("id").asString();
        assertThat(cancel(firstId, first.get("version").asLong()).status()).isEqualTo(200);
        reply("VehicleReserved", first);
        awaitCommands(firstId, "ReleaseVehicle", 2);
        assertThat(status(firstId)).isEqualTo("CANCELLED");

        // case 2: reply applied first, then a cancel with the version read before it
        JsonNode second = signing();
        String secondId = second.get("id").asString();
        long staleVersion = version(secondId);
        reply("VehicleReserved", second);
        awaitStatus(secondId, "SIGNED");
        assertThat(cancel(secondId, staleVersion).status()).isEqualTo(409);
        assertThat(status(secondId)).isEqualTo("SIGNED");
    }

    @Test
    void malformedMessage(CapturedOutput log) {
        JsonNode s = signing();
        String id = s.get("id").asString();
        String marker = "PAYLOAD-MARKER-" + UUID.randomUUID();
        var m1 = send("""
                {"tenantId":"acme","eventId":"%s","type":"Unknown%s","occurredAt":"2026-12-15T10:00:00Z","contractId":"%s","vehicleId":"%s"}"""
                .formatted(UUID.randomUUID(), marker, id, vehicleOf(s)), id);
        var m2 = send("""
                {"tenantId":"acme","eventId":"%s","type":"VehicleReserved","occurredAt":"2026-12-15T10:00:00Z","contractId":"not-a-uuid-%s","vehicleId":"%s"}"""
                .formatted(UUID.randomUUID(), marker, vehicleOf(s)), id);
        reply("VehicleReserved", s);
        awaitStatus(id, "SIGNED");
        assertThat(log.getAll()).doesNotContain(marker);
        assertLogsPosition(log.getAll(), m1);
        assertLogsPosition(log.getAll(), m2);
    }


    static void assertLogsPosition(String log, RecordMetadata m) {
        java.util.regex.Pattern pos = java.util.regex.Pattern
                .compile(java.util.regex.Pattern.quote(m.topic() + "-" + m.partition() + "@" + m.offset()) + "(?!\\d)");
        assertThat(log.lines().toList()).as("log line for " + m).anyMatch(l -> pos.matcher(l).find());
    }

    // ---- Contract events and outbox ----

    @Test
    void eventFields() throws Exception {
        JsonNode s = signing();
        String id = s.get("id").asString();
        assertThat(cancel(id, s.get("version").asLong()).status()).isEqualTo(200);
        awaitCommands(id, "ReserveVehicle", 1);
        awaitCommands(id, "ReleaseVehicle", 1);
        for (String type : List.of("ReserveVehicle", "ReleaseVehicle")) {
            Path example = Path.of("../../docs/events/" + type + ".json");
            assertThat(example).as("catalog example for " + type).exists();
            Set<String> expected = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
            Msg m = commandsOf(id, type).get(0);
            assertThat(new HashSet<>(m.json().propertyNames())).as(type).isEqualTo(expected)
                    .isEqualTo(type.equals("ReserveVehicle")
                            ? Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId", "startDate")
                            : Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "vehicleId"));
            assertThat(UUID.fromString(m.json().get("eventId").asString())).isNotNull();
            assertThat(m.json().get("contractId").asString()).isEqualTo(id);
            assertThat(m.json().get("vehicleId").asString()).isEqualTo(vehicleOf(s));
            assertThat(Instant.parse(m.json().get("occurredAt").asString())).isNotNull();
            assertThat(m.raw()).doesNotContain("Olena").doesNotContain("Koval").doesNotContain("24000")
                    .doesNotContain("Volkswagen");
        }
    }

    @Test
    void brokerUnavailable() throws Exception {
        var docker = kafka.getDockerClient();
        docker.pauseContainerCmd(kafka.getContainerId()).exec();
        boolean paused = true;
        try {
            JsonNode d = draft("2026-12-20");
            String id = d.get("id").asString();
            assertThat(sign(id, d.get("version").asLong()).status()).isEqualTo(202);
            Thread.sleep(3000);
            assertThat(jdbc.queryForObject(
                    "select count(*) from outbox where payload::json->>'contractId' = ? and sent_at is not null",
                    Integer.class, id)).isZero();
            docker.unpauseContainerCmd(kafka.getContainerId()).exec();
            paused = false;
            awaitCommands(id, "ReserveVehicle", 1);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                    "select count(*) from outbox where payload::json->>'contractId' = ? and sent_at is not null",
                    Integer.class, id)).isEqualTo(1));
        } finally {
            if (paused) docker.unpauseContainerCmd(kafka.getContainerId()).exec();
        }
    }

    @Test
    void rollbackLeavesNoCommand() {
        // Same mechanism as saveFails, on the cancel transaction: the ReleaseVehicle insert throws.
        JsonNode s = signing();
        String id = s.get("id").asString();
        awaitCommands(id, "ReserveVehicle", 1);
        jdbc.execute("create table test_fail_vehicle (vehicle_id text primary key)");
        jdbc.execute("""
                create function test_fail_outbox() returns trigger language plpgsql as $$
                begin
                  if exists (select 1 from test_fail_vehicle where vehicle_id = new.message_key) then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger test_fail_outbox_trg before insert on outbox "
                + "for each row execute function test_fail_outbox()");
        try {
            jdbc.update("insert into test_fail_vehicle values (?)", vehicleOf(s));
            assertThat(cancel(id, s.get("version").asLong()).status()).isNotEqualTo(200);
            assertThat(status(id)).isEqualTo("SIGNING");
            assertThat(jdbc.queryForObject(
                    "select count(*) from outbox where payload::json->>'contractId' = ? and payload::json->>'type' = 'ReleaseVehicle'",
                    Integer.class, id)).isZero();
            await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(commandsOf(id, "ReleaseVehicle")).isEmpty());
        } finally {
            jdbc.execute("drop trigger if exists test_fail_outbox_trg on outbox");
            jdbc.execute("drop function if exists test_fail_outbox()");
            jdbc.execute("drop table if exists test_fail_vehicle");
        }
    }

    // ---- Cancel a contract ----

    @Test
    void cancelADraft() {
        JsonNode d = draft("2026-12-20");
        String id = d.get("id").asString();
        Resp r = cancel(id, d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("CANCELLED");
        assertThat(r.body().get("cancellation").get("reason").asString()).isEqualTo("Customer changed the car");
        assertThat(r.body().get("cancellation").get("cancelledBy").asString()).isEqualTo("sales");
        assertThat(r.body().get("schedule")).isEqualTo(d.get("schedule"));
        assertNoCommands(id);
    }

    @Test
    void cancelWhileSigning() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        Resp r = cancel(id, s.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("CANCELLED");
        awaitCommands(id, "ReleaseVehicle", 1);
        assertThat(commandsOf(id, "ReleaseVehicle").get(0).key()).isEqualTo(vehicleOf(s));
    }

    @Test
    void cancelASignedContractBeforeItsStart() {
        JsonNode s = signed("2026-12-16");
        String id = s.get("id").asString();
        Resp r = cancel(id, version(id));
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(status(id)).isEqualTo("CANCELLED");
        awaitCommands(id, "ReleaseVehicle", 1);
        assertThat(commandsOf(id, "ReleaseVehicle").get(0).key()).isEqualTo(vehicleOf(s));
    }

    @Test
    void signedContractThatHasStarted() {
        JsonNode s = signed("2026-12-15");
        String id = s.get("id").asString();
        assertThat(cancel(id, version(id)).status()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("SIGNED");
        assertThat(commandsOf(id, "ReleaseVehicle")).isEmpty();
    }

    @Test
    void cancelStaleVersion() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        assertThat(cancel(id, s.get("version").asLong() + 5).status()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("SIGNING");
    }

    @Test
    void cancelTwice() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        Resp first = cancel(id, s.get("version").asLong());
        assertThat(first.status()).isEqualTo(200);
        assertThat(cancel(id, first.body().get("version").asLong()).status()).isEqualTo(409);
    }

    // ---- Find contracts ----

    @Test
    void filterByANewStatus() {
        signed("2026-12-20");
        draft("2026-12-20");
        Resp r = call("GET", "/api/contracts?status=SIGNED&size=100", null, sales());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("items").size()).isGreaterThanOrEqualTo(1);
        r.body().get("items").forEach(n -> assertThat(n.get("status").asString()).isEqualTo("SIGNED"));
        Resp signingList = call("GET", "/api/contracts?status=SIGNING", null, sales());
        assertThat(signingList.status()).isEqualTo(200);
    }

    // ---- Contract access by role ----

    @Test
    void creditOfficerCannotSign() {
        JsonNode d = draft("2026-12-20");
        String credit = TestJwt.token("credit", "credit-officer");
        assertThat(signAs(d.get("id").asString(), "{\"version\":0}", credit).status()).isEqualTo(403);
        // 403 comes before 422
        assertThat(signAs(d.get("id").asString(), "{}", credit).status()).isEqualTo(403);
        assertThat(status(d.get("id").asString())).isEqualTo("DRAFT");
    }

    @Test
    void signWithoutAToken() {
        JsonNode d = draft("2026-12-20");
        String id = d.get("id").asString();
        assertThat(signAs(id, "{\"version\":0}", null).status()).isEqualTo(401);
        assertThat(signAs(id, "{\"version\":0}", TestJwt.wrongKey("sales", "sales")).status()).isEqualTo(401);
        assertThat(signAs(id, "{\"version\":0}", TestJwt.expired("sales", "sales")).status()).isEqualTo(401);
    }

    @Test
    void adminCanSign() {
        JsonNode d = draft("2026-12-20");
        Resp r = signAs(d.get("id").asString(), "{\"version\":" + d.get("version").asLong() + "}",
                TestJwt.token("root", "admin"));
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
    }
}
