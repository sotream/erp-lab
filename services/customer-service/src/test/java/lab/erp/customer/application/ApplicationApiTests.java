package lab.erp.customer.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lab.erp.customer.FixedClockConfig;
import lab.erp.customer.TestcontainersConfiguration;
import lab.erp.customer.security.TestJwt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
class ApplicationApiTests {

    record Resp(int status, String contentType, String raw, JsonNode body) {}

    record FleetCall(String method, String path, String authorization) {}

    record StubVehicle(String vin, String status, String listPrice) {}

    static final JsonMapper JSON = JsonMapper.builder().build();

    // ---- Fleet stub: GET /api/fleet/vehicles/{id}; unknown ids answer 404; DOWN closes the connection ----

    static final Map<String, StubVehicle> VEHICLES = new ConcurrentHashMap<>();
    static final List<FleetCall> CALLS = new CopyOnWriteArrayList<>();
    static volatile boolean fleetDown;
    static final HttpServer FLEET = startFleet();

    static HttpServer startFleet() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/fleet/vehicles/", ex -> {
                CALLS.add(new FleetCall(ex.getRequestMethod(), ex.getRequestURI().getPath(),
                        ex.getRequestHeaders().getFirst("Authorization")));
                if (fleetDown) {
                    ex.close(); // no response at all
                    return;
                }
                String id = ex.getRequestURI().getPath().substring("/api/fleet/vehicles/".length());
                StubVehicle v = VEHICLES.get(id);
                byte[] out;
                int code;
                if (v == null || !"GET".equals(ex.getRequestMethod())) {
                    code = 404;
                    out = "{\"title\":\"Not Found\",\"status\":404}".getBytes();
                } else {
                    code = 200;
                    out = ("{\"id\":\"%s\",\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,"
                            + "\"listPrice\":\"%s\",\"mileageKm\":12,\"status\":\"%s\",\"version\":0}")
                            .formatted(id, v.vin(), v.listPrice(), v.status()).getBytes();
                }
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(code, out.length);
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
        // FLEET_SERVICE_URL resolves into this key in application.yml
        r.add("fleet-service.url", () -> "http://127.0.0.1:" + FLEET.getAddress().getPort());
    }

    @AfterAll
    static void stopFleet() { FLEET.stop(0); }

    static int vinCounter;

    static String vehicle(String status, String listPrice) {
        String id = UUID.randomUUID().toString();
        VEHICLES.put(id, new StubVehicle("WVWZZZ1KZAW%06d".formatted(++vinCounter), status, listPrice));
        return id;
    }

    static String inStock(String listPrice) { return vehicle("IN_STOCK", listPrice); }

    // ---- plumbing ----

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    RestClient http;

    @BeforeEach
    void setUp() {
        try {
            jdbc.update("delete from lease_application");
            jdbc.update("delete from customer");
        } catch (DataAccessException tableNotBuiltYet) {
            // tables arrive with V1/V2; until then tests must fail on their assertions
        }
        VEHICLES.clear();
        CALLS.clear();
        fleetDown = false;
        http = RestClient.create("http://localhost:" + port);
    }

    Resp call(String method, String path, String json, String token) {
        var spec = http.method(HttpMethod.valueOf(method)).uri(path);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            JsonNode node = null;
            try {
                node = text.isBlank() ? null : JSON.readTree(text);
            } catch (Exception notJson) {
                // leave null, assertions will report it
            }
            var ct = res.getHeaders().getContentType();
            return new Resp(res.getStatusCode().value(), ct == null ? "" : ct.toString(), text, node);
        });
    }

    static String sales() { return TestJwt.token("sales", "sales"); }
    static String credit() { return TestJwt.token("credit", "credit-officer"); }
    static String fleetMgr() { return TestJwt.token("fleet", "fleet-manager"); }

    void assertProblem(Resp r, int status) {
        assertThat(r.status()).isEqualTo(status);
        assertThat(r.contentType()).startsWith("application/problem+json");
    }

    void assertNames(Resp r, String... fields) {
        for (String f : fields) assertThat(r.raw()).contains(f);
    }

    String person() {
        return customer("{\"kind\":\"PERSON\",\"firstName\":\"Olena\",\"lastName\":\"Koval\","
                + "\"dateOfBirth\":\"1990-04-12\",\"email\":\"%s@example.com\"}".formatted(UUID.randomUUID()));
    }

    String company() {
        return customer("{\"kind\":\"COMPANY\",\"companyName\":\"Nordlicht Logistik GmbH\","
                + "\"registrationNumber\":\"HRB %d\",\"email\":\"%s@nordlicht.example\"}"
                .formatted(100000 + (int) (Math.random() * 899999), UUID.randomUUID()));
    }

    String customer(String json) {
        Resp r = call("POST", "/api/customers", json, sales());
        assertThat(r.status()).as("customer created through the API").isEqualTo(201);
        return r.body().get("id").asString();
    }

    static String app(String customerId, String vehicleId, int term, String down, String income, String obligations) {
        return ("{\"customerId\":\"%s\",\"vehicleId\":\"%s\",\"termMonths\":%d,\"downPayment\":\"%s\","
                + "\"monthlyIncome\":\"%s\",\"monthlyObligations\":\"%s\"}")
                .formatted(customerId, vehicleId, term, down, income, obligations);
    }

    Resp submit(String json) { return call("POST", "/api/applications", json, sales()); }

    /** 24000.00 car, 4800.00 down, 48 months, income 4000.00, obligations 300.00: APPROVED. */
    Resp submitApproved(String customerId) {
        return submit(app(customerId, inStock("24000.00"), 48, "4800.00", "4000.00", "300.00"));
    }

    /** Down payment 1000.00 over 60 months: IN_REVIEW. */
    Resp submitInReview(String customerId) {
        return submit(app(customerId, inStock("24000.00"), 60, "1000.00", "4000.00", "300.00"));
    }

    /** 30000.00 car, income 2000.00, obligations 800.00: REJECTED. */
    Resp submitRejected(String customerId) {
        return submit(app(customerId, inStock("30000.00"), 36, "3000.00", "2000.00", "800.00"));
    }

    static String decision(String decision, String reason, Object version) {
        return "{\"decision\":\"%s\",\"reason\":\"%s\",\"version\":%s}".formatted(decision, reason, version);
    }

    Resp decide(String id, String body, String token) {
        return call("POST", "/api/applications/" + id + "/decision", body, token);
    }

    // ---- Submit a lease application ----

    @Test
    void submitForAnInStockVehicle() {
        String token = sales();
        String vehicleId = inStock("24000.00");
        Resp r = call("POST", "/api/applications", app(person(), vehicleId, 48, "4800.00", "4000.00", "300.00"), token);
        assertThat(r.status()).isEqualTo(201);
        JsonNode v = r.body().get("vehicle");
        assertThat(v.get("vin").asString()).isEqualTo(VEHICLES.get(vehicleId).vin());
        assertThat(v.get("make").asString()).isEqualTo("Volkswagen");
        assertThat(v.get("model").asString()).isEqualTo("Golf");
        assertThat(v.get("listPrice").asString()).isEqualTo("24000.00");
        assertThat(r.body().get("score").asInt()).isEqualTo(83);
        assertThat(r.body().get("status").asString()).isEqualTo("APPROVED");
        assertThat(r.body().get("reasons").isArray()).isTrue();
        assertThat(r.body().get("reasons")).isNotEmpty();
        assertThat(r.body().get("version").isNumber()).isTrue();
        assertThat(r.body().get("submittedAt").asString()).isNotBlank();
        assertThat(CALLS).as("caller's bearer token is forwarded to Fleet")
                .isNotEmpty().allSatisfy(c -> assertThat(c.authorization()).isEqualTo("Bearer " + token));
    }

    // ---- Validation order ----

    @Test
    void invalidFields() {
        Resp r = submit(app(person(), inStock("24000.00"), 6, "4800.00", "0.00", "300.00"));
        assertProblem(r, 422);
        assertNames(r, "termMonths", "monthlyIncome");
        assertThat(CALLS).as("fleet not called").isEmpty();
    }

    @Test
    void invalidFieldsWhileFleetIsDown() {
        fleetDown = true;
        Resp r = submit(app(person(), inStock("24000.00"), 6, "4800.00", "4000.00", "300.00"));
        assertProblem(r, 422);
        assertNames(r, "termMonths");
    }

    @Test
    void unknownCustomer() {
        Resp r = submit(app(UUID.randomUUID().toString(), inStock("24000.00"), 48, "4800.00", "4000.00", "300.00"));
        assertProblem(r, 422);
        assertNames(r, "customerId");
    }

    @Test
    void downPaymentAboveTheListPrice() {
        Resp r = submit(app(person(), inStock("24000.00"), 48, "30000.00", "4000.00", "300.00"));
        assertProblem(r, 422);
        assertNames(r, "downPayment");
    }

    @Test
    void unknownField() {
        String json = ("{\"customerId\":\"%s\",\"vehicleId\":\"%s\",\"termMonths\":48,\"downPayment\":\"12000.00\","
                + "\"monthlyRevenue\":\"50000.00\",\"monthlyObligations\":\"2000.00\"}")
                .formatted(company(), inStock("60000.00"));
        Resp r = submit(json);
        assertProblem(r, 422);
        assertNames(r, "monthlyRevenue", "monthlyIncome");
    }

    @Test
    void tinyIncomeIsRejectedNotAnError() {
        // 9999999999.99 is the largest obligation the request accepts (10 integer digits)
        Resp r = submit(app(person(), inStock("24000.00"), 48, "4800.00", "0.01", "9999999999.99"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("status").asString()).isEqualTo("REJECTED");
        assertThat(r.body().get("score").asInt()).isZero();
    }

    // ---- Vehicle availability ----

    @Test
    void unknownVehicle() {
        Resp r = submit(app(person(), UUID.randomUUID().toString(), 48, "4800.00", "4000.00", "300.00"));
        assertProblem(r, 422);
        assertNames(r, "vehicleId");
    }

    @Test
    void vehicleNotInStock() {
        String customerId = person();
        Resp r = submit(app(customerId, vehicle("LEASED", "24000.00"), 48, "4800.00", "4000.00", "300.00"));
        assertProblem(r, 409);
        assertThat(stored(customerId)).isZero();
    }

    @Test
    void fleetUnavailable() {
        String customerId = person();
        fleetDown = true;
        Resp r = submit(app(customerId, inStock("24000.00"), 48, "4800.00", "4000.00", "300.00"));
        assertProblem(r, 503);
        assertThat(stored(customerId)).isZero();
    }

    @Test
    void vehicleUntouched() {
        String vehicleId = inStock("24000.00");
        Resp r = submit(app(person(), vehicleId, 48, "4800.00", "4000.00", "300.00"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("status").asString()).isEqualTo("APPROVED");
        assertThat(CALLS).isNotEmpty().allSatisfy(c -> assertThat(c.method()).isEqualTo("GET"));
        assertThat(VEHICLES.get(vehicleId).status()).isEqualTo("IN_STOCK");
    }

    int stored(String customerId) {
        Resp r = call("GET", "/api/applications?customerId=" + customerId, null, sales());
        assertThat(r.status()).isEqualTo(200);
        return r.body().get("items").size();
    }

    // ---- Decisions ----

    @Test
    void approveAfterReview() {
        Resp s = submitInReview(person());
        assertThat(s.status()).isEqualTo(201);
        assertThat(s.body().get("status").asString()).isEqualTo("IN_REVIEW");
        String id = s.body().get("id").asString();
        Resp r = decide(id, decision("APPROVED", "Stable employment, confirmed by phone", s.body().get("version").asLong()), credit());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("APPROVED");
        JsonNode d = r.body().get("decision");
        assertThat(d.get("reason").asString()).isEqualTo("Stable employment, confirmed by phone");
        assertThat(d.get("decidedBy").asString()).isEqualTo("credit");
        assertThat(d.get("decidedAt").asString()).isNotBlank();
        assertThat(call("GET", "/api/applications/" + id, null, sales()).body().get("status").asString())
                .isEqualTo("APPROVED");
    }

    @Test
    void alreadyDecidedApproved() {
        Resp s = submitApproved(person());
        Resp r = decide(s.body().get("id").asString(),
                decision("REJECTED", "Changed my mind", s.body().get("version").asLong()), credit());
        assertProblem(r, 409);
    }

    @Test
    void alreadyDecidedRejected() {
        Resp s = submitRejected(person());
        Resp r = decide(s.body().get("id").asString(),
                decision("APPROVED", "Changed my mind", s.body().get("version").asLong()), credit());
        assertProblem(r, 409);
    }

    @Test
    void staleVersion() {
        // only a decision changes the version, which also leaves review, so "stale" is a version that differs
        Resp s = submitInReview(person());
        String id = s.body().get("id").asString();
        long stale = s.body().get("version").asLong() + 1;
        Resp r = decide(id, decision("APPROVED", "Looks fine", stale), credit());
        assertProblem(r, 409);
        assertThat(call("GET", "/api/applications/" + id, null, credit()).body().get("status").asString())
                .isEqualTo("IN_REVIEW");
    }

    @Test
    void parallelDecisions() throws Exception {
        Resp s = submitInReview(person());
        String id = s.body().get("id").asString();
        String body = decision("APPROVED", "Looks fine", s.body().get("version").asLong());
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Resp>> fs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return decide(id, body, credit());
                }));
            }
            go.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Resp> f : fs) codes.add(f.get().status());
            assertThat(codes).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void invalidDecision() {
        Resp s = submitInReview(person());
        String id = s.body().get("id").asString();
        long v = s.body().get("version").asLong();
        Resp maybe = decide(id, decision("MAYBE", "ok", v), credit());
        assertProblem(maybe, 422);
        assertNames(maybe, "decision");
        Resp empty = decide(id, decision("APPROVED", "", v), credit());
        assertProblem(empty, 422);
        assertNames(empty, "reason");
        Resp tooLong = decide(id, decision("APPROVED", "x".repeat(501), v), credit());
        assertProblem(tooLong, 422);
        assertNames(tooLong, "reason");
        Resp noVersion = decide(id, "{\"decision\":\"APPROVED\",\"reason\":\"ok\"}", credit());
        assertProblem(noVersion, 422);
        assertNames(noVersion, "version");
    }

    @Test
    void unknownApplication() {
        Resp r = decide(UUID.randomUUID().toString(), decision("APPROVED", "ok", 0), credit());
        assertProblem(r, 404);
    }

    @Test
    void forbiddenBeforeNotFound() {
        Resp r = decide(UUID.randomUUID().toString(), decision("APPROVED", "ok", 0), sales());
        assertProblem(r, 403);
    }

    // ---- Find applications ----

    void setSubmittedAt(String id, String instant) {
        jdbc.update("update lease_application set submitted_at = ? where id = ?",
                java.sql.Timestamp.from(Instant.parse(instant)), UUID.fromString(id));
    }

    @Test
    void reviewQueue() {
        String c = person();
        String older = submitInReview(c).body().get("id").asString();
        String approved = submitApproved(c).body().get("id").asString();
        String newer = submitInReview(c).body().get("id").asString();
        setSubmittedAt(older, "2026-11-01T10:00:00Z");
        setSubmittedAt(approved, "2026-11-02T10:00:00Z");
        setSubmittedAt(newer, "2026-11-03T10:00:00Z");
        Resp r = call("GET", "/api/applications?status=IN_REVIEW", null, credit());
        assertThat(r.status()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        for (JsonNode n : r.body().get("items")) {
            assertThat(n.get("status").asString()).isEqualTo("IN_REVIEW");
            ids.add(n.get("id").asString());
        }
        assertThat(ids).containsExactly(newer, older);
        assertThat(r.body().get("total").asInt()).isEqualTo(2);
    }

    @Test
    void aCustomersApplications() {
        String a = person();
        String b = person();
        String mine = submitApproved(a).body().get("id").asString();
        submitApproved(b);
        Resp r = call("GET", "/api/applications?customerId=" + a, null, sales());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("items")).hasSize(1);
        assertThat(r.body().get("items").get(0).get("id").asString()).isEqualTo(mine);
        assertThat(r.body().get("items").get(0).get("customerId").asString()).isEqualTo(a);
    }

    @Test
    void badFilter() {
        assertProblem(call("GET", "/api/applications?status=PARKED", null, sales()), 400);
        assertProblem(call("GET", "/api/applications?customerId=not-a-uuid", null, sales()), 400);
    }

    @Test
    void unknownCustomerIdGivesAnEmptyPage() {
        Resp r = call("GET", "/api/applications?customerId=" + UUID.randomUUID(), null, sales());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("items")).isEmpty();
        assertThat(r.body().get("total").asInt()).isZero();
    }

    // ---- Access by role ----

    @Test
    void salesCannotDecide() {
        Resp s = submitInReview(person());
        Resp r = decide(s.body().get("id").asString(),
                decision("APPROVED", "ok", s.body().get("version").asLong()), sales());
        assertProblem(r, 403);
    }

    @Test
    void creditOfficerCannotSubmit() {
        Resp r = call("POST", "/api/applications",
                app(person(), inStock("24000.00"), 48, "4800.00", "4000.00", "300.00"), credit());
        assertProblem(r, 403);
    }

    @Test
    void fleetManagerCannotRead() {
        assertProblem(call("GET", "/api/applications", null, fleetMgr()), 403);
    }

    @Test
    void missingTokenIs401() {
        assertThat(call("GET", "/api/applications", null, null).status()).isEqualTo(401);
    }
}
