package lab.erp.fleet.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import lab.erp.fleet.TestSpans;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the observability spec on fleet-service (add-observability task 2.1). Test names follow the scenario
 * names. The whole class runs with the container log settings (ECS), so one context serves every test.
 *
 * <p>Pinned names (Boot 4.2 reference, Actuator "Metrics", "Spring MVC Metrics"): the observation is
 * {@code http.server.requests} (default of {@code management.observations.http.server.requests.name}); Prometheus
 * series {@code http_server_requests_seconds_count} with tags {@code method}, {@code uri} (the route template),
 * {@code status}, {@code outcome}, {@code exception}, {@code error}.
 *
 * <p>Pinned log fields (Boot 4.2 reference, "Structured Logging", ECS format): {@code @timestamp},
 * {@code log.level}, {@code log.logger}, {@code message}, {@code service.name} (from
 * {@code spring.application.name}) and, from the MDC filled by Micrometer Tracing, {@code trace.id} and
 * {@code span.id}. The parser flattens nested objects, so {@code {"trace":{"id":..}}} reads as {@code trace.id}.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "logging.structured.format.console=ecs")
@AutoConfigureTracing
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, TestSpans.Config.class,
        ObservabilityTests.Probe.class})
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityTests {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT = "00-" + TRACE + "-00f067aa0ba902b7-01";
    static final String MARKER = "trace-probe-marker";
    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";
    static final Pattern UUID_RE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** A request handler that writes one log line, so the test needs no knowledge of the service's own lines. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {
        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }

    @RestController
    static class ProbeController {
        private static final Logger LOG = LoggerFactory.getLogger("lab.erp.fleet.observability.probe");

        @GetMapping("/api/fleet/trace-probe")
        String probe() {
            LOG.info(MARKER);
            return "ok";
        }
    }

    record Resp(int status, String text) {}

    @LocalServerPort int port;
    @Autowired KafkaContainer kafka;
    RestClient http;

    @BeforeEach
    void setUp() {
        TestSpans.EXPORTER.reset();
        http = RestClient.create("http://localhost:" + port);
    }

    // ---- helpers ----

    static String fleet() { return TestJwt.token("fleet", "fleet-manager"); }

    Resp call(String method, String path, String token, String traceparent, String json) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (traceparent != null) spec.header("traceparent", traceparent);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> new Resp(res.getStatusCode().value(),
                new String(res.getBody().readAllBytes())));
    }

    Resp get(String path) { return call("GET", path, fleet(), null, null); }

    String scrape() {
        Resp r = call("GET", "/actuator/prometheus", null, null, null);
        assertThat(r.status()).as("GET /actuator/prometheus without a token").isEqualTo(200);
        return r.text();
    }

    String registerVehicle() {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        Resp r = call("POST", "/api/fleet/vehicles", fleet(), null,
                "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":28990.00,\"mileageKm\":12}"
                        .formatted(vin));
        assertThat(r.status()).as(r.text()).isEqualTo(201);
        return JSON.readTree(r.text()).get("id").asString();
    }

    /** Flattens one JSON log line into dotted keys. */
    static java.util.Map<String, String> flatten(JsonNode n) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        flatten("", n, out);
        return out;
    }

    static void flatten(String prefix, JsonNode n, java.util.Map<String, String> out) {
        if (n.isObject()) {
            n.propertyNames().forEach(k -> flatten(prefix.isEmpty() ? k : prefix + "." + k, n.get(k), out));
        } else {
            out.put(prefix, n.asString());
        }
    }

    static List<String> linesWith(CapturedOutput output, String needle) {
        List<String> out = new ArrayList<>();
        for (String l : output.getAll().split("\\R")) if (l.contains(needle)) out.add(l);
        return out;
    }

    // ---- Every log line written in a trace carries its trace id ----

    @Test
    void logLineDuringARequest(CapturedOutput output) {
        Resp r = call("GET", "/api/fleet/trace-probe", fleet(), PARENT, null);
        assertThat(r.status()).as("probe request").isEqualTo(200);

        List<String> lines = linesWith(output, MARKER);
        assertThat(lines).as("the probe's log line").hasSize(1);
        assertThat(lines.get(0)).contains(TRACE);
    }

    @Test
    void structuredLineInAContainer(CapturedOutput output) throws Exception {
        Resp r = call("GET", "/api/fleet/trace-probe", fleet(), PARENT, null);
        assertThat(r.status()).as("probe request").isEqualTo(200);

        List<String> lines = linesWith(output, MARKER);
        assertThat(lines).as("the probe's log line").hasSize(1);
        var fields = flatten(JSON.readTree(lines.get(0))); // fails if the line is not one JSON object
        assertThat(fields).containsEntry("service.name", "fleet-service") // ECS: from spring.application.name
                .containsEntry("log.level", "INFO") // ECS: log.level
                .containsEntry("message", MARKER) // ECS: message
                .containsEntry("trace.id", TRACE) // ECS: trace.id, from the Micrometer Tracing MDC
                .containsKeys("@timestamp", "log.logger", "span.id");
    }

    // ---- Metrics are exposed for scraping ----

    @Test
    void httpMetricsAfterARequest() {
        String id = registerVehicle();
        assertThat(get("/api/fleet/vehicles/" + id).status()).isEqualTo(200);

        // http.server.requests -> http_server_requests_seconds_count{method,uri,status,outcome,..}
        assertThat(scrape().lines()).as("HTTP server series for the route template with its status")
                .anySatisfy(l -> assertThat(l)
                        .startsWith("http_server_requests_seconds_count{")
                        .contains("uri=\"/api/fleet/vehicles/{id}\"")
                        .contains("method=\"GET\"")
                        .contains("status=\"200\""));
    }

    // ---- Actuator exposes only health and metrics ----

    @Test
    void otherEndpointsAreNotExposed() {
        for (String endpoint : List.of("env", "beans", "loggers", "metrics")) {
            int anonymous = call("GET", "/actuator/" + endpoint, null, null, null).status();
            assertThat(anonymous).as("/actuator/" + endpoint).isIn(404, 401);
            // signed in, the security rules may answer 403 (not 404); the spec only rules out 200
            int signedIn = call("GET", "/actuator/" + endpoint, fleet(), null, null).status();
            assertThat(signedIn).as("/actuator/" + endpoint + " signed in").isIn(404, 401, 403);
        }
    }

    // ---- Probes create no traces ----

    @Test
    void scrapeAndHealthCheck() {
        assertThat(call("GET", "/actuator/health", null, null, null).status()).isEqualTo(200);
        assertThat(call("GET", "/actuator/prometheus", null, null, null).status()).as("scrape").isEqualTo(200);
        // a real request afterwards: once its span is exported, the probe spans would be too
        assertThat(get("/api/fleet/vehicles").status()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(TestSpans.spans())
                .as("a span for the API request").anySatisfy(s -> assertThat(TestSpans.describe(s))
                        .contains("/api/fleet/vehicles")));
        assertThat(TestSpans.spans()).as("no span for health or prometheus")
                .noneSatisfy(s -> assertThat(TestSpans.describe(s)).contains("actuator"));
    }

    // ---- Traces, metrics and logs hold no personal data or amounts ----

    @Test
    void metricTags() {
        String vehicle = registerVehicle();
        get("/api/fleet/vehicles/" + vehicle);
        get("/api/fleet/vehicles/" + UUID.randomUUID()); // 404 with an id in the path

        String body = scrape();
        assertThat(body).as("HTTP series exist").contains("http_server_requests_seconds_count");
        for (String line : body.lines().filter(l -> !l.startsWith("#")).toList()) {
            int open = line.indexOf('{');
            if (open < 0) continue;
            assertThat(line.substring(open, line.lastIndexOf('}') + 1)).as("tags of %s", line)
                    .doesNotContainPattern(UUID_RE);
        }
    }

    @Test
    void returnRecorded(CapturedOutput output) throws Exception {
        String damageText = "Gouge-on-left-door-ZX81";
        String amount = "7654.32";
        String vehicle = registerVehicle();
        String contract = UUID.randomUUID().toString();
        try (KafkaProducer<String, String> producer = producer();
                KafkaConsumer<String, String> consumer = consumer()) {
            producer.send(new ProducerRecord<>(COMMANDS, vehicle,
                    ("{\"tenantId\":\"acme\",\"eventId\":\"%s\",\"type\":\"ReserveVehicle\",\"occurredAt\":\"2026-10-01T10:00:00Z\","
                            + "\"contractId\":\"%s\",\"vehicleId\":\"%s\",\"startDate\":\"2026-01-01\"}")
                            .formatted(UUID.randomUUID(), contract, vehicle))).get();
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(
                    JSON.readTree(get("/api/fleet/vehicles/" + vehicle).text).get("status").asString())
                    .isEqualTo("LEASED"));
            long version = JSON.readTree(get("/api/fleet/vehicles/" + vehicle).text).get("version").asLong();

            Resp r = call("POST", "/api/fleet/vehicles/" + vehicle + "/return", fleet(), PARENT,
                    "{\"version\":%d,\"odometerKm\":5000,\"damages\":[{\"description\":\"%s\",\"amount\":%s}]}"
                            .formatted(version, damageText, amount));
            assertThat(r.status()).as(r.text()).isEqualTo(201);

            ConsumerRecord<String, String> published = await().atMost(Duration.ofSeconds(10)).until(() -> {
                for (var rec : consumer.poll(Duration.ofMillis(200))) {
                    if (contract.equals(rec.key()) && rec.value().contains("VehicleReturned")) return rec;
                }
                return null;
            }, rec -> rec != null);
            StringBuilder headers = new StringBuilder();
            published.headers().forEach(h -> headers.append(h.key()).append('=')
                    .append(new String(h.value())).append('\n'));
            assertThat(published.value() + headers).doesNotContain(damageText).doesNotContain(amount);
        }

        List<SpanData> spans = TestSpans.spans();
        assertThat(spans).as("spans exported for the requests").isNotEmpty();
        for (String text : TestSpans.texts(spans)) {
            assertThat(text).doesNotContain(damageText).doesNotContain(amount);
        }
        assertThat(output.getAll()).doesNotContain(damageText).doesNotContain(amount);
    }

    KafkaProducer<String, String> producer() {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return new KafkaProducer<>(p);
    }

    KafkaConsumer<String, String> consumer() {
        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        c.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        c.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(c);
        consumer.subscribe(List.of(EVENTS));
        return consumer;
    }
}
