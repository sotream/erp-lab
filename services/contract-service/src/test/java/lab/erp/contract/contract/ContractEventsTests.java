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
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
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
 * Scenarios of "Contract events for Billing" and "Billing service reads a contract" (specs/contracts, add-billing).
 * Test names map to scenario names. Topic {@code contract.contract-events}, key = contract id; catalog examples
 * docs/events/{ContractSigned,ContractCancelled}.json. Clock: Europe/Berlin, today 2026-12-15.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class ContractEventsTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String EVENTS_IN = "fleet.vehicle-events";
    static final String TOPIC = "contract.contract-events";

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
    final List<Msg> events = new CopyOnWriteArrayList<>();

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
        consumer.subscribe(List.of(TOPIC));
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
                    events.add(new Msg(r.key(), r.value(), j));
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

    Resp sign(String id, long version) {
        return call("POST", "/api/contracts/" + id + "/sign", "{\"version\":" + version + "}", sales());
    }

    Resp cancelAs(String id, long version, String token) {
        return call("POST", "/api/contracts/" + id + "/cancel",
                "{\"version\":%d,\"reason\":\"Customer changed the car\"}".formatted(version), token);
    }

    Resp cancel(String id, long version) { return cancelAs(id, version, sales()); }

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

    JsonNode signing() {
        JsonNode d = draft("2026-12-20");
        Resp r = sign(d.get("id").asString(), d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        return r.body();
    }

    void reply(String type, String eventId, JsonNode c) {
        String id = c.get("id").asString();
        String reason = type.equals("VehicleReservationRejected") ? ",\"reason\":\"NOT_IN_STOCK\"" : "";
        String payload = """
                {"tenantId":"acme","eventId":"%s","type":"%s","occurredAt":"2026-12-15T10:00:00Z","contractId":"%s","vehicleId":"%s"%s}"""
                .formatted(eventId, type, id, vehicleOf(c), reason);
        try {
            producer.send(new ProducerRecord<>(EVENTS_IN, id, payload)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void reply(String type, JsonNode c) { reply(type, UUID.randomUUID().toString(), c); }

    void awaitStatus(String id, String expected) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(status(id)).isEqualTo(expected));
    }

    JsonNode signed(String startDate) {
        JsonNode d = draft(startDate);
        Resp r = sign(d.get("id").asString(), d.get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(202);
        JsonNode s = r.body();
        reply("VehicleReserved", s);
        awaitStatus(s.get("id").asString(), "SIGNED");
        return s;
    }

    List<Msg> eventsOf(String contractId, String type) {
        return events.stream().filter(m -> m.json() != null
                && contractId.equals(m.json().path("contractId").asString())
                && type.equals(m.json().path("type").asString())).toList();
    }

    void awaitEvents(String contractId, String type, int n) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(eventsOf(contractId, type)).hasSize(n));
    }

    int outboxRows(String contractId, String type) {
        return jdbc.queryForObject(
                "select count(*) from outbox where payload::json->>'contractId' = ? and payload::json->>'type' = ?",
                Integer.class, contractId, type);
    }

    /** Lets the relay run a few ticks, then asserts no contract event (row or message) exists for the contract. */
    void assertNoContractEvents(String contractId) {
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(outboxRows(contractId, "ContractSigned")).isZero();
            assertThat(outboxRows(contractId, "ContractCancelled")).isZero();
            assertThat(events.stream().filter(m -> m.raw().contains(contractId))).isEmpty();
        });
    }

    // ---- Contract events for Billing ----

    @Test
    void signedContractIsAnnounced() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        reply("VehicleReserved", s);
        awaitStatus(id, "SIGNED");
        awaitEvents(id, "ContractSigned", 1);
        assertThat(eventsOf(id, "ContractSigned").get(0).key()).isEqualTo(id);
        assertThat(eventsOf(id, "ContractCancelled")).isEmpty();
    }

    @Test
    void cancelOfASignedContractIsAnnounced() {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        Resp r = cancel(id, get(id).body().get("version").asLong());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        awaitEvents(id, "ContractCancelled", 1);
        assertThat(eventsOf(id, "ContractCancelled").get(0).key()).isEqualTo(id);
        // the vehicle release goes out in the same transaction, on its own topic
        assertThat(outboxRows(id, "ReleaseVehicle")).isEqualTo(1);
        assertThat(outboxRows(id, "ContractCancelled")).isEqualTo(1);
        assertThat(eventsOf(id, "ContractSigned")).hasSize(1);
    }

    @Test
    void noEventForContractsBillingNeverSaw() {
        // a draft is cancelled
        JsonNode d = draft("2026-12-20");
        String draftId = d.get("id").asString();
        assertThat(cancel(draftId, d.get("version").asLong()).status()).isEqualTo(200);

        // a SIGNING contract is cancelled by sales
        JsonNode s = signing();
        String signingId = s.get("id").asString();
        assertThat(cancel(signingId, s.get("version").asLong()).status()).isEqualTo(200);

        // a SIGNING contract is cancelled by system after VehicleReservationRejected
        JsonNode r = signing();
        String rejectedId = r.get("id").asString();
        reply("VehicleReservationRejected", r);
        awaitStatus(rejectedId, "CANCELLED");

        assertNoContractEvents(draftId);
        assertNoContractEvents(signingId);
        assertNoContractEvents(rejectedId);
    }

    @Test
    void duplicateReply() {
        JsonNode s = signing();
        String id = s.get("id").asString();
        String event = UUID.randomUUID().toString();
        reply("VehicleReserved", event, s);
        reply("VehicleReserved", event, s);
        awaitStatus(id, "SIGNED");
        awaitEvents(id, "ContractSigned", 1);
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(eventsOf(id, "ContractSigned")).hasSize(1);
            assertThat(outboxRows(id, "ContractSigned")).isEqualTo(1);
        });
    }

    @Test
    void eventFields() throws Exception {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        assertThat(cancel(id, get(id).body().get("version").asLong()).status()).isEqualTo(200);
        awaitEvents(id, "ContractSigned", 1);
        awaitEvents(id, "ContractCancelled", 1);
        for (String type : List.of("ContractSigned", "ContractCancelled")) {
            Path example = Path.of("../../docs/events/" + type + ".json");
            assertThat(example).as("catalog example for " + type).exists();
            Set<String> expected = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
            Msg m = eventsOf(id, type).get(0);
            assertThat(new HashSet<>(m.json().propertyNames())).as(type).isEqualTo(expected)
                    .isEqualTo(Set.of("eventId", "type", "occurredAt", "tenantId", "contractId"));
            assertThat(UUID.fromString(m.json().get("eventId").asString())).isNotNull();
            assertThat(m.json().get("contractId").asString()).isEqualTo(id);
            assertThat(Instant.parse(m.json().get("occurredAt").asString())).isNotNull();
            assertThat(m.raw()).doesNotContain("Olena").doesNotContain("Koval").doesNotContain("24000")
                    .doesNotContain("Volkswagen");
        }
    }

    @Test
    void rollbackLeavesNoEvent() {
        // The ContractSigned outbox insert throws, so the transaction that makes the contract SIGNED rolls back.
        JsonNode s = signing();
        String id = s.get("id").asString();
        jdbc.execute("create table test_fail_contract (contract_id text primary key)");
        jdbc.execute("""
                create function test_fail_signed() returns trigger language plpgsql as $$
                begin
                  if new.payload::json->>'type' = 'ContractSigned'
                     and exists (select 1 from test_fail_contract where contract_id = new.message_key) then
                    raise exception 'test: outbox insert fails';
                  end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger test_fail_signed_trg before insert on outbox "
                + "for each row execute function test_fail_signed()");
        try {
            jdbc.update("insert into test_fail_contract values (?)", id);
            reply("VehicleReserved", s);
            await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
                assertThat(status(id)).isEqualTo("SIGNING");
                assertThat(outboxRows(id, "ContractSigned")).isZero();
                assertThat(eventsOf(id, "ContractSigned")).isEmpty();
            });
        } finally {
            jdbc.execute("drop trigger if exists test_fail_signed_trg on outbox");
            jdbc.execute("drop function if exists test_fail_signed()");
            jdbc.execute("drop table if exists test_fail_contract");
        }
    }

    // ---- Billing service reads a contract ----

    @Test
    void billingReadsTheSchedule() {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        Resp r = call("GET", "/api/contracts/" + id, null, billing());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("SIGNED");
        assertThat(r.body().get("customerId").asString()).isEqualTo(get(id).body().get("customerId").asString());
        assertThat(r.body().get("customerName").asString()).isEqualTo("Olena Koval");
        assertThat(r.body().get("schedule")).hasSize(48);
        assertThat(r.body().get("schedule")).isEqualTo(get(id).body().get("schedule"));
    }

    @Test
    void billingCannotListOrWrite() {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        long version = get(id).body().get("version").asLong();
        String token = billing();
        assertThat(call("GET", "/api/contracts", null, token).status()).isEqualTo(403);
        assertThat(call("POST", "/api/quotes", "{}", token).status()).isEqualTo(403);
        assertThat(call("POST", "/api/contracts", "{}", token).status()).isEqualTo(403);
        assertThat(call("POST", "/api/contracts/" + id + "/sign", "{\"version\":" + version + "}", token).status())
                .isEqualTo(403);
        assertThat(cancelAs(id, version, token).status()).isEqualTo(403);
        assertThat(status(id)).isEqualTo("SIGNED");
    }

    @Test
    void userTokensWithoutTheRoleKeepTheirRules() {
        JsonNode s = signed("2026-12-20");
        String id = s.get("id").asString();
        assertThat(call("GET", "/api/contracts/" + id, null, TestJwt.token("credit", "credit-officer")).status())
                .isEqualTo(call("GET", "/api/contracts/" + id, null, sales()).status());
        assertThat(call("GET", "/api/contracts", null, sales()).status()).isEqualTo(200);
        assertThat(call("GET", "/api/contracts/" + id, null, null).status()).isEqualTo(401);
    }
}
