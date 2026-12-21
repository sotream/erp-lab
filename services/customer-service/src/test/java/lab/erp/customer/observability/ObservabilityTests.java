package lab.erp.customer.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import lab.erp.customer.FixedClockConfig;
import lab.erp.customer.TestSpans;
import lab.erp.customer.TestcontainersConfiguration;
import lab.erp.customer.security.TestJwt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the observability spec on customer-service (add-observability task 2.1). Test names follow the
 * scenario names. The Fleet stub records the {@code traceparent} of each call it gets.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class, TestSpans.Config.class})
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";

    static final String FIRST = "Wilhelmina";
    static final String LAST = "Quillfeather-Zeta";
    static final String EMAIL = "wilhelmina.quillfeather@example.test";
    static final String BIRTH = "1987-03-09";

    // ---- Fleet stub: answers an IN_STOCK vehicle for any id, records the traceparent header ----

    static final List<String> FLEET_TRACEPARENTS = new CopyOnWriteArrayList<>();
    static final HttpServer FLEET = startFleet();

    static HttpServer startFleet() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/fleet/vehicles/", ex -> {
                String h = ex.getRequestHeaders().getFirst("traceparent");
                FLEET_TRACEPARENTS.add(h == null ? "" : h);
                String id = ex.getRequestURI().getPath().substring("/api/fleet/vehicles/".length());
                byte[] out = ("{\"id\":\"%s\",\"vin\":\"WVWZZZ1KZAW000001\",\"make\":\"Volkswagen\",\"model\":\"Golf\","
                        + "\"year\":2024,\"listPrice\":\"24000.00\",\"mileageKm\":12,\"status\":\"IN_STOCK\","
                        + "\"version\":0}").formatted(id).getBytes(StandardCharsets.UTF_8);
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
    static void fleetUrl(DynamicPropertyRegistry r) {
        r.add("fleet-service.url", () -> "http://127.0.0.1:" + FLEET.getAddress().getPort());
    }

    @AfterAll
    static void stopFleet() { FLEET.stop(0); }

    record Resp(int status, String text) {}

    @LocalServerPort int port;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.web.client.RestClient.Builder rest;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    RestClient http;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from lease_application");
        jdbc.update("delete from customer");
        FLEET_TRACEPARENTS.clear();
        TestSpans.EXPORTER.reset();
        http = RestClient.create("http://localhost:" + port);
    }

    Resp call(String method, String path, String traceparent, String json) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path)
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales"));
        if (traceparent != null) spec.header("traceparent", traceparent);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> new Resp(res.getStatusCode().value(),
                new String(res.getBody().readAllBytes())));
    }

    String register(String first, String last, String dob, String email) {
        Resp r = call("POST", "/api/customers", PARENT,
                "{\"kind\":\"PERSON\",\"firstName\":\"%s\",\"lastName\":\"%s\",\"dateOfBirth\":\"%s\",\"email\":\"%s\"}"
                        .formatted(first, last, dob, email));
        assertThat(r.status()).as("customer registered through the API: " + r.text()).isEqualTo(201);
        return JSON.readTree(r.text()).get("id").asString();
    }

    // ---- A request keeps one trace across the gateway and the services ----

    @Test
    void serviceToServiceCallKeepsTheTrace() {
        String customer = register("Olena", "Koval", "1990-04-12", UUID.randomUUID() + "@example.test");

        Resp r = call("POST", "/api/applications", PARENT,
                ("{\"customerId\":\"%s\",\"vehicleId\":\"%s\",\"termMonths\":48,\"downPayment\":\"4800.00\","
                        + "\"monthlyIncome\":\"4000.00\",\"monthlyObligations\":\"300.00\"}")
                        .formatted(customer, UUID.randomUUID()));

        assertThat(r.status()).as(r.text()).isEqualTo(201);
        assertThat(FLEET_TRACEPARENTS).as("calls to Fleet").isNotEmpty()
                .allSatisfy(h -> assertThat(h).startsWith("00-" + TRACE + "-"));
    }

    // ---- Traces, metrics and logs hold no personal data or amounts ----

    @Test
    void customerRegistered(CapturedOutput output) {
        register(FIRST, LAST, BIRTH, EMAIL);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("spans exported for the registration").isNotEmpty());
        for (String text : TestSpans.texts(TestSpans.spans())) {
            assertThat(text).doesNotContain(FIRST).doesNotContain(LAST).doesNotContain(EMAIL).doesNotContain(BIRTH);
        }
        assertThat(output.getAll()).doesNotContain(FIRST).doesNotContain(LAST).doesNotContain(EMAIL)
                .doesNotContain(BIRTH);
    }

    @Test
    void customerSearch() {
        register(FIRST, LAST, BIRTH, EMAIL);
        TestSpans.EXPORTER.reset();

        Resp r = http.get().uri("/api/customers?q={q}", LAST)
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales"))
                .header("traceparent", PARENT)
                .exchange((req, res) -> new Resp(res.getStatusCode().value(), new String(res.getBody().readAllBytes())));

        assertThat(r.status()).as(r.text()).isEqualTo(200);
        assertThat(r.text()).as("the search found the customer").contains(LAST);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("spans exported for the search").isNotEmpty());
        for (String text : TestSpans.texts(TestSpans.spans())) {
            assertThat(text).doesNotContain(LAST).doesNotContain("q=");
        }
    }

    /** D9: a client span must not show the query either; the Fleet call has none, so this call uses the injected builder. */
    @Test
    void customerSearchOnAnOutgoingClientCall() {
        // the Fleet stub answers any path under /api/fleet/vehicles/, which is enough for a call with a query
        RestClient client = rest.clone().baseUrl("http://127.0.0.1:" + FLEET.getAddress().getPort()).build();
        client.get().uri("/api/fleet/vehicles/{id}?q={q}", UUID.randomUUID(), LAST).retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("client span exported").isNotEmpty());
        for (String text : TestSpans.texts(TestSpans.spans())) {
            assertThat(text).doesNotContain(LAST).doesNotContain("q=");
        }
    }
}
