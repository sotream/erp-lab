package lab.erp.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Scenarios of the observability spec on the gateway (add-observability task 2.1). One stub backend plays Fleet
 * and Customer and records the headers of the request it gets. Test names follow the scenario names.
 *
 * <p>The gateway's request metric is pinned from the Spring Cloud Gateway 2026.0 reference ("Metrics" section,
 * GatewayMetricsFilter, enabled by {@code spring.cloud.gateway.server.webflux.metrics.enabled}, prefix
 * {@code spring.cloud.gateway}): timer {@code spring.cloud.gateway.requests}, Prometheus series
 * {@code spring_cloud_gateway_requests_seconds_count} with tags {@code routeId}, {@code routeUri},
 * {@code outcome}, {@code status} (the HttpStatus name, e.g. OK), {@code httpStatusCode} (e.g. 200) and
 * {@code httpMethod}.
 */
@SpringBootTest
@AutoConfigureWebTestClient
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({TestAuth.Repo.class, TestSpans.Config.class})
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityTests {

    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";
    static final String SURNAME = "Zielinski-Quartermain";
    static final Pattern UUID_RE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    static final AtomicReference<String> traceparent = new AtomicReference<>();
    static final AtomicReference<String> seenUri = new AtomicReference<>();
    static final HttpServer BACKEND = start();

    static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                traceparent.set(ex.getRequestHeaders().getFirst("traceparent"));
                seenUri.set(ex.getRequestURI().toString());
                byte[] out = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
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
    static void props(DynamicPropertyRegistry r) {
        String url = "http://localhost:" + BACKEND.getAddress().getPort();
        r.add("FLEET_SERVICE_URL", () -> url);
        r.add("CUSTOMER_SERVICE_URL", () -> url);
    }

    @AfterAll
    static void stop() {
        BACKEND.stop(0);
    }

    @Autowired ApplicationContext ctx;
    @Autowired WebTestClient anonymous;

    @BeforeEach
    void reset() {
        traceparent.set(null);
        seenUri.set(null);
        TestSpans.EXPORTER.reset();
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", java.time.Instant.now().plusSeconds(300)));
    }

    WebTestClient fleetUser() {
        return TestAuth.secure(ctx).mutateWith(TestAuth.fleetUser(ctx));
    }

    WebTestClient salesUser() {
        return TestAuth.secure(ctx).mutateWith(SecurityMockServerConfigurers.mockOidcLogin()
                .clientRegistration(TestAuth.appRegistration(ctx))
                .idToken(t -> t.claim("preferred_username", "sales")
                        .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of("sales"))))
                .userInfoToken(u -> u.claim("preferred_username", "sales"))
                .authorities(new SimpleGrantedAuthority("ROLE_sales")));
    }

    String scrape() {
        return anonymous.get().uri("/actuator/prometheus").exchange()
                .expectStatus().isOk() // pinned: 200 without a session
                .expectBody(String.class).returnResult().getResponseBody();
    }

    static String traceIdOf(String header) {
        Matcher m = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$")
                .matcher(header == null ? "" : header);
        assertThat(m.matches()).as("W3C traceparent, was: %s", header).isTrue();
        return m.group(1);
    }

    // ---- A request keeps one trace across the gateway and the services ----

    @Test
    void requestThroughTheShell() {
        fleetUser().get().uri("/api/fleet/vehicles").header("traceparent", PARENT).exchange().expectStatus().isOk();

        assertThat(traceIdOf(traceparent.get())).as("trace id the service received").isEqualTo(TRACE);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("gateway spans exported").isNotEmpty()
                .allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(TRACE)));
    }

    @Test
    void requestWithoutATraceHeader() {
        fleetUser().get().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();

        String started = traceIdOf(traceparent.get());
        assertThat(started).isNotEqualTo("0".repeat(32));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("gateway spans exported").isNotEmpty()
                .allSatisfy(s -> assertThat(s.getTraceId()).isEqualTo(started)));
    }

    // ---- The gateway writes one access line per routed request ----

    @Test
    void accessLine(CapturedOutput output) {
        UUID vehicle = UUID.randomUUID();
        fleetUser().get().uri("/api/fleet/vehicles/" + vehicle).header("traceparent", PARENT).exchange()
                .expectStatus().isOk();

        // the logger name of the access filter is fixed by design D5
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(accessLines(output)).hasSize(1));
        String line = accessLines(output).get(0);
        assertThat(line).contains("fleet").contains("GET").contains("200").contains(TRACE);
        assertThat(line).as("a duration").containsPattern("(?i)\\d+(\\.\\d+)?\\s*ms|duration");
        assertThat(line).doesNotContain(vehicle.toString()).doesNotContain("/api/fleet");
    }

    static List<String> accessLines(CapturedOutput output) {
        List<String> out = new ArrayList<>();
        for (String l : output.getAll().split("\\R")) {
            if (l.contains("lab.erp.gateway.access")) out.add(l);
        }
        return out;
    }

    // ---- Metrics are exposed for scraping ----

    @Test
    void gatewayMetricsPerRoute() {
        fleetUser().get().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();

        String body = scrape();
        // spring.cloud.gateway.requests -> spring_cloud_gateway_requests_seconds_count{routeId,status,httpStatusCode,..}
        assertThat(body.lines())
                .as("request series for route id fleet with its status")
                .anySatisfy(l -> assertThat(l)
                        .startsWith("spring_cloud_gateway_requests_seconds_count{")
                        .contains("routeId=\"fleet\"")
                        .contains("httpStatusCode=\"200\""));
    }

    // ---- Actuator exposes only health and metrics ----

    @Test
    void otherEndpointsAreNotExposed() {
        for (String endpoint : List.of("env", "beans", "loggers", "metrics")) {
            for (WebTestClient c : List.of(anonymous, fleetUser())) {
                c.get().uri("/actuator/" + endpoint).exchange().expectStatus().value(
                        status -> assertThat(status).as("/actuator/" + endpoint).isIn(404, 401));
            }
        }
    }

    @Test
    void metricsAreNotReachableThroughTheApiRoutes() {
        // /api/actuator/prometheus has no route: 404 when signed in, 401 anonymous, never a metric series
        String signedIn = fleetUser().get().uri("/api/actuator/prometheus").exchange().expectStatus().value(
                s -> assertThat(s).isIn(404, 401)).expectBody(String.class).returnResult().getResponseBody();
        assertThat(signedIn == null ? "" : signedIn).doesNotContain("# TYPE");
        assertThat(seenUri.get()).as("nothing was routed to a backend").isNull();
    }

    // ---- Traces, metrics and logs hold no personal data or amounts ----

    @Test
    void customerSearch() {
        salesUser().get().uri(b -> b.path("/api/customers").queryParam("q", SURNAME).build())
                .header("traceparent", PARENT).exchange().expectStatus().isOk();

        assertThat(seenUri.get()).as("the stub got the query").contains(SURNAME);
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("gateway spans exported").isNotEmpty());
        // the span names and attributes come from the Spring Cloud Gateway 2026.0 and Boot 4.2 HTTP observations
        for (String text : TestSpans.texts(TestSpans.spans())) {
            assertThat(text).doesNotContain(SURNAME).doesNotContain("q=");
        }
    }

    @Test
    void metricTags() {
        fleetUser().get().uri("/api/fleet/vehicles/" + UUID.randomUUID()).exchange().expectStatus().isOk();

        String body = scrape();
        assertThat(body).as("the gateway has recorded the request").contains("spring_cloud_gateway_requests_seconds_count");
        for (String line : body.lines().filter(l -> !l.startsWith("#")).toList()) {
            int open = line.indexOf('{');
            if (open < 0) continue;
            assertThat(line.substring(open, line.lastIndexOf('}') + 1)).as("tags of %s", line).doesNotContainPattern(UUID_RE);
        }
    }
}
