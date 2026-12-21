package lab.erp.contract.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import lab.erp.contract.SettableClockConfig;
import lab.erp.contract.TestSpans;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * Scenario "Service-to-service call keeps the trace" on contract-service (add-observability task 2.1). The
 * customer-service stub answers any application and customer id and records the {@code traceparent} it receives.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class, TestSpans.Config.class})
class ObservabilityTests {

    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";

    static final List<String> TRACEPARENTS = new CopyOnWriteArrayList<>();
    static final HttpServer STUB = startStub();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/", ex -> {
                String h = ex.getRequestHeaders().getFirst("traceparent");
                TRACEPARENTS.add(h == null ? "" : h);
                String path = ex.getRequestURI().getPath();
                String customer = "11111111-2222-4333-8444-555555555555";
                String body;
                if (path.startsWith("/api/applications/")) {
                    String id = path.substring("/api/applications/".length());
                    body = """
                            {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                             "model":"Golf","listPrice":"24000.00"},"termMonths":48,"downPayment":"4800.00","status":"APPROVED",
                             "version":1,"monthlyIncome":"4000.00","reasons":[],"score":700}"""
                            .formatted(id, customer, UUID.randomUUID());
                } else {
                    body = """
                            {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                             "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(customer);
                }
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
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

    @BeforeEach
    void setUp() {
        TRACEPARENTS.clear();
        TestSpans.EXPORTER.reset();
    }

    @Test
    void serviceToServiceCallKeepsTheTrace() {
        int status = RestClient.create("http://localhost:" + port).post().uri("/api/contracts")
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales"))
                .header("traceparent", PARENT)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"applicationId\":\"%s\",\"residualPercent\":30,\"kmPerYear\":15000}".formatted(UUID.randomUUID()))
                .exchange((req, res) -> res.getStatusCode().value());

        assertThat(status).as("contract prepared").isEqualTo(201);
        assertThat(TRACEPARENTS).as("calls to customer-service").isNotEmpty()
                .allSatisfy(h -> assertThat(h).startsWith("00-" + TRACE + "-"));
    }
}
