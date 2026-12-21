package lab.erp.contract.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;
import lab.erp.contract.SettableClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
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
 * Scenarios "Contracts by saga state" and "State changes between scrapes" of add-observability (specs/observability,
 * design D8). Contracts are put in SIGNING, RETURNING and SIGNED through the API and a test producer on
 * {@code fleet.vehicle-events}. The database is shared with other tests, so values are compared with a baseline read
 * from the same endpoint first.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class SagaGaugeTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String VEHICLE_EVENTS = "fleet.vehicle-events";

    static final HttpServer STUB = startStub();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/", ex -> {
                String path = ex.getRequestURI().getPath();
                String id = path.substring(path.lastIndexOf('/') + 1);
                String body = path.startsWith("/api/applications/")
                        ? """
                        {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                         "model":"Golf","listPrice":"24000.00"},"termMonths":48,"downPayment":"4800.00","status":"APPROVED",
                         "version":1,"monthlyIncome":"4000.00","reasons":[],"score":700}"""
                                .formatted(id, id, UUID.nameUUIDFromBytes(id.getBytes()))
                        : """
                        {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                         "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(id);
                byte[] out = body.getBytes();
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
    RestClient http;
    KafkaProducer<String, String> producer;

    @BeforeEach
    void setUp() {
        SettableClockConfig.CLOCK.setDate("2026-12-15");
        http = RestClient.create("http://localhost:" + port);
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer = new KafkaProducer<>(p);
    }

    @AfterEach
    void tearDown() { producer.close(); }

    // ---- gauge ----

    /** The value of {@code erp_saga_contracts{status=...}}, empty when the series is not exposed. */
    Optional<Double> gauge(String status) {
        String text = http.get().uri("/actuator/prometheus").retrieve().body(String.class);
        var m = Pattern.compile("(?m)^erp_saga_contracts\\{[^}]*status=\"" + status + "\"[^}]*} (\\S+)$").matcher(text);
        return m.find() ? Optional.of(Double.parseDouble(m.group(1))) : Optional.empty();
    }

    double baseline(String status) {
        assertThat(gauge(status)).as("erp_saga_contracts{status=%s} exposed", status).isPresent();
        return gauge(status).get();
    }

    // ---- saga steps ----

    String sales() { return TestJwt.token("sales", "sales"); }

    JsonNode call(HttpMethod method, String uri, String json) {
        return http.method(method).uri(uri).header("Authorization", "Bearer " + sales())
                .contentType(MediaType.APPLICATION_JSON).body(json == null ? "" : json)
                .retrieve().body(JsonNode.class);
    }

    /** A contract in SIGNING; the returned node is the 202 body. */
    JsonNode signing() {
        String app = UUID.randomUUID().toString();
        String id = call(HttpMethod.POST, "/api/contracts",
                "{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(app))
                .get("id").asString();
        jdbc.update("update contract set start_date = '2026-12-20'::date where id = ?::uuid", id);
        long version = get(id).get("version").asLong();
        return call(HttpMethod.POST, "/api/contracts/" + id + "/sign", "{\"version\":" + version + "}");
    }

    JsonNode get(String id) {
        return http.get().uri("/api/contracts/" + id).header("Authorization", "Bearer " + sales())
                .retrieve().body(JsonNode.class);
    }

    void event(JsonNode c, String type, String rest) {
        String id = c.get("id").asString();
        String json = """
                {"tenantId":"acme","eventId":"%s","type":"%s","occurredAt":"2026-12-15T10:00:00Z","contractId":"%s","vehicleId":"%s"%s}"""
                .formatted(UUID.randomUUID(), type, id, c.get("vehicle").get("id").asString(), rest);
        try {
            producer.send(new ProducerRecord<>(VEHICLE_EVENTS, id, json)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void awaitStatus(JsonNode c, String expected) {
        String id = c.get("id").asString();
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(get(id).get("status").asString()).isEqualTo(expected));
    }

    void signed(JsonNode c) {
        event(c, "VehicleReserved", "");
        awaitStatus(c, "SIGNED");
    }

    // ---- scenarios ----

    @Test
    void contractsBySagaState() {
        double signing = baseline("SIGNING");
        double returning = baseline("RETURNING");

        JsonNode r = signing();
        signed(r);
        event(r, "VehicleReturned", ",\"returnId\":\"" + UUID.randomUUID() + "\"");
        awaitStatus(r, "RETURNING");
        signed(signing()); // SIGNED, counted by neither status
        signing();
        signing();

        assertThat(gauge("SIGNING")).contains(signing + 2);
        assertThat(gauge("RETURNING")).contains(returning + 1);
    }

    @Test
    void stateChangesBetweenScrapes() {
        JsonNode c = signing();
        double before = baseline("SIGNING");

        signed(c);

        assertThat(gauge("SIGNING")).contains(before - 1);
    }

    @Test
    void buyoutsInFlight() {
        double before = baseline("BUYING_OUT");
        JsonNode c = signing();
        signed(c);
        SettableClockConfig.CLOCK.setDate("2031-01-11"); // after the end of the 48 months from 2026-12-20
        call(HttpMethod.POST, "/api/contracts/" + c.get("id").asString() + "/buyout",
                "{\"version\":" + get(c.get("id").asString()).get("version").asLong() + "}");

        assertThat(gauge("BUYING_OUT")).contains(before + 1);
    }
}
