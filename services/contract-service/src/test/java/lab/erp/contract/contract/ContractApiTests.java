package lab.erp.contract.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.Timestamp;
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
import lab.erp.contract.FixedClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.AfterAll;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * `contracts` scenarios. Fixed clock: today is 2026-12-15, annual rate 0.0590.
 *
 * <p>Requests: POST /api/contracts {applicationId, residualPercent, kmPerYear, startDate?};
 * POST /api/contracts/{id}/cancel {version, reason}; GET /api/contracts/{id};
 * GET /api/contracts?status&customerId&applicationId&page&size.
 *
 * <p>Response (ContractResponse): id, applicationId, customerId, customerName,
 * vehicle{id, vin, make, model, listPrice}, termMonths, downPayment, residualPercent, residualValue, kmPerYear,
 * annualRate, monthlyPayment, totalPayments, totalInterest, startDate, status (DRAFT|SIGNING|SIGNED|CANCELLED),
 * cancellation{reason, cancelledBy, cancelledAt} (null/absent while DRAFT), createdBy, version,
 * schedule[{number, dueDate, payment, interest, principal, balance}] (detail and 201 only).
 * List: {items[], page, size, total} page of summaries
 * (as in CustomerPage); amounts are strings. Errors: problem+json with errors[{field, message}].
 * DB: table `contract` has `created_at` (used to control ordering).
 *
 * <p>Customer-service stub: GET /api/applications/{id} and /api/customers/{id}; "down" closes the connection.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
class ContractApiTests {

    record Resp(int status, String contentType, String location, String raw, JsonNode body) {}

    record Call(String path, String authorization) {}

    static final JsonMapper JSON = JsonMapper.builder().build();

    // ---- customer-service stub ----

    static final Map<String, String> APPS = new ConcurrentHashMap<>();
    static final Map<String, String> CUSTOMERS = new ConcurrentHashMap<>();
    static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    static volatile boolean down;
    static final HttpServer STUB = startStub();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/", ex -> {
                String path = ex.getRequestURI().getPath();
                CALLS.add(new Call(path, ex.getRequestHeaders().getFirst("Authorization")));
                if (down) {
                    ex.close();
                    return;
                }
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

    static String person(String id) {
        String b = """
                {"id":"%s","kind":"PERSON","firstName":"Olena","lastName":"Koval","dateOfBirth":"1990-04-12",
                 "email":"olena@example.com","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(id);
        CUSTOMERS.put(id, b);
        return id;
    }

    static String company(String id) {
        String b = """
                {"id":"%s","kind":"COMPANY","companyName":"Nordlicht Logistik GmbH","registrationNumber":"HRB 1",
                 "email":"fleet@nordlicht.example","registeredAt":"2026-01-01T10:00:00Z"}""".formatted(id);
        CUSTOMERS.put(id, b);
        return id;
    }

    /** Stores an application in the stub and returns its id. */
    static String app(String status, String customerId, String price, int term, String down) {
        String id = UUID.randomUUID().toString();
        APPS.put(id, """
                {"id":"%s","customerId":"%s","vehicle":{"id":"%s","vin":"WVWZZZ1KZAW000001","make":"Volkswagen",
                 "model":"Golf","listPrice":"%s"},"termMonths":%d,"downPayment":"%s","status":"%s","version":1,
                 "monthlyIncome":"4000.00","reasons":[],"score":700}"""
                .formatted(id, customerId, UUID.randomUUID(), price, term, down, status));
        return id;
    }

    static String approved() {
        return app("APPROVED", person(UUID.randomUUID().toString()), "24000.00", 48, "4800.00");
    }

    // ---- HTTP ----

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        down = false;
        CALLS.clear();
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
            var ct = res.getHeaders().getContentType();
            return new Resp(res.getStatusCode().value(), ct == null ? null : ct.toString(),
                    res.getHeaders().getFirst("Location"), text, node);
        });
    }

    static String token(String user, String role) { return TestJwt.token(user, role); }

    static String prepareBody(String appId, String residual, int km) {
        return """
                {"applicationId":"%s","residualPercent":%s,"kmPerYear":%d}""".formatted(appId, residual, km);
    }

    Resp prepare(String appId) { return prepare(appId, "30", 15000); }

    Resp prepare(String appId, String residual, int km) {
        return call("POST", "/api/contracts", prepareBody(appId, residual, km), token("sales", "sales"));
    }

    Resp get(String path, String user, String role) { return call("GET", path, null, token(user, role)); }

    Resp readAsSales(String path) { return get(path, "sales", "sales"); }

    Resp cancel(String id, long version, String reason) {
        return call("POST", "/api/contracts/" + id + "/cancel",
                "{\"version\":%d,\"reason\":\"%s\"}".formatted(version, reason), token("sales", "sales"));
    }

    JsonNode created(Resp r) {
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r.body();
    }

    static void assertNames(Resp r, String... fields) {
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        for (String f : fields) assertThat(r.raw()).as("names " + f).contains("\"" + f + "\"");
    }

    int contractsFor(String appId) {
        return jdbc.queryForObject("select count(*) from contract where application_id = ?::uuid", Integer.class, appId);
    }

    // ---- prepare ----

    @Test
    void termsComeFromTheApplication() {
        String a = approved();
        Resp r = call("POST", "/api/contracts",
                """
                {"applicationId":"%s","residualPercent":30,"kmPerYear":15000,"termMonths":36}""".formatted(a),
                token("sales", "sales"));
        assertNames(r, "termMonths");
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void draftFromAnApprovedApplication() {
        String customer = UUID.randomUUID().toString();
        String a = app("APPROVED", person(customer), "24000.00", 48, "4800.00");
        Resp r = prepare(a);
        JsonNode c = created(r);
        assertThat(r.location()).as("Location").endsWith("/api/contracts/" + c.get("id").asString());
        assertThat(c.get("version").asLong()).isZero();
        assertThat(c.get("status").asString()).isEqualTo("DRAFT");
        assertThat(c.get("applicationId").asString()).isEqualTo(a);
        assertThat(c.get("customerId").asString()).isEqualTo(customer);
        assertThat(c.get("termMonths").asInt()).isEqualTo(48);
        assertThat(c.get("downPayment").asString()).isEqualTo("4800.00");
        assertThat(c.get("residualPercent").asString()).isEqualTo("30");
        assertThat(c.get("residualValue").asString()).isEqualTo("7200.00");
        assertThat(c.get("kmPerYear").asInt()).isEqualTo(15000);
        assertThat(c.get("vehicle").get("vin").asString()).isEqualTo("WVWZZZ1KZAW000001");
        assertThat(c.get("vehicle").get("make").asString()).isEqualTo("Volkswagen");
        assertThat(c.get("vehicle").get("model").asString()).isEqualTo("Golf");
        assertThat(c.get("vehicle").get("listPrice").asString()).isEqualTo("24000.00");
        assertThat(c.get("monthlyPayment").asString()).isEqualTo("316.67");
        assertThat(c.get("annualRate").asString()).isEqualTo("0.0590");
        assertThat(c.get("createdBy").asString()).isEqualTo("sales");
        assertThat(c.get("schedule")).hasSize(48);
        assertThat(contractsFor(a)).isEqualTo(1);
        assertThat(readAsSales("/api/contracts/" + c.get("id").asString()).status()).isEqualTo(200);
    }

    @Test
    void callersTokenIsForwardedToTheCustomerService() {
        String a = approved();
        String t = token("sales", "sales");
        call("POST", "/api/contracts", prepareBody(a, "30", 15000), t);
        assertThat(CALLS).isNotEmpty();
        assertThat(CALLS).allSatisfy(c -> assertThat(c.authorization()).isEqualTo("Bearer " + t));
        assertThat(CALLS).extracting(Call::path).contains("/api/applications/" + a);
    }

    @Test
    void applicationInReview() {
        String a = app("IN_REVIEW", person(UUID.randomUUID().toString()), "24000.00", 48, "4800.00");
        assertThat(prepare(a).status()).isEqualTo(409);
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void unknownApplication() {
        String a = UUID.randomUUID().toString();
        assertNames(prepare(a), "applicationId");
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void secondContractForOneApplication() {
        String a = approved();
        created(prepare(a));
        assertThat(prepare(a).status()).isEqualTo(409);
        assertThat(contractsFor(a)).isEqualTo(1);
    }

    @Test
    void afterACancelledDraft() {
        String a = approved();
        JsonNode first = created(prepare(a));
        assertThat(cancel(first.get("id").asString(), first.get("version").asLong(), "changed mind").status())
                .isEqualTo(200);
        JsonNode second = created(prepare(a));
        assertThat(second.get("id").asString()).isNotEqualTo(first.get("id").asString());
        assertThat(contractsFor(a)).isEqualTo(2);
    }

    @Test
    void parallelPrepares() throws Exception {
        String a = approved();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Resp>> fs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return prepare(a);
                }));
            }
            go.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Resp> f : fs) codes.add(f.get().status());
            assertThat(codes).containsExactlyInAnyOrder(201, 409);
            assertThat(contractsFor(a)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void nothingFinanced() {
        String a = app("APPROVED", person(UUID.randomUUID().toString()), "24000.00", 48, "20000.00");
        assertNames(prepare(a, "20", 15000), "residualPercent");
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void noToken() {
        String a = approved();
        assertThat(call("POST", "/api/contracts", prepareBody(a, "30", 15000), null).status()).isEqualTo(401);
    }

    @Test
    void customerServiceDown() {
        String a = approved();
        down = true;
        Resp r = prepare(a);
        assertThat(r.status()).as(r.raw()).isEqualTo(503);
        assertThat(r.contentType()).contains("problem+json");
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void applicationsCustomerIsMissing() {
        String a = app("APPROVED", UUID.randomUUID().toString(), "24000.00", 48, "4800.00");
        assertThat(prepare(a).status()).isEqualTo(503);
        assertThat(contractsFor(a)).isZero();
    }

    @Test
    void invalidFieldsFirstWhileCustomerServiceDown() {
        String a = approved();
        down = true;
        assertNames(prepare(a, "60", 15000), "residualPercent");
    }

    @Test
    void fieldErrorsBeforeTheLookup() {
        String a = app("IN_REVIEW", person(UUID.randomUUID().toString()), "24000.00", 48, "4800.00");
        assertNames(prepare(a, "60", 15000), "residualPercent");
    }

    // ---- customer snapshot ----

    @Test
    void customerNames() {
        String pa = app("APPROVED", person(UUID.randomUUID().toString()), "24000.00", 48, "4800.00");
        String ca = app("APPROVED", company(UUID.randomUUID().toString()), "24000.00", 48, "4800.00");
        Resp p = prepare(pa);
        Resp c = prepare(ca);
        assertThat(created(p).get("customerName").asString()).isEqualTo("Olena Koval");
        assertThat(created(c).get("customerName").asString()).isEqualTo("Nordlicht Logistik GmbH");
        for (Resp r : List.of(p, c, readAsSales("/api/contracts/" + p.body().get("id").asString()))) {
            assertThat(r.raw()).doesNotContain("email").doesNotContain("dateOfBirth")
                    .doesNotContain("olena@example.com").doesNotContain("1990-04-12");
        }
        Integer cols = jdbc.queryForObject("""
                select count(*) from information_schema.columns
                where table_name = 'contract' and column_name in ('email', 'date_of_birth')""", Integer.class);
        assertThat(cols).isZero();
    }

    // ---- cancel ----

    @Test
    void cancelADraft() {
        JsonNode c = created(prepare(approved()));
        Resp r = cancel(c.get("id").asString(), c.get("version").asLong(), "Customer changed the car");
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("status").asString()).isEqualTo("CANCELLED");
        JsonNode x = r.body().get("cancellation");
        assertThat(x.get("reason").asString()).isEqualTo("Customer changed the car");
        assertThat(x.get("cancelledBy").asString()).isEqualTo("sales");
        assertThat(Instant.parse(x.get("cancelledAt").asString())).isEqualTo(Instant.parse("2026-12-15T10:00:00Z"));
        assertThat(r.body().get("version").asLong()).isGreaterThan(c.get("version").asLong());
    }

    @Test
    void staleVersion() {
        JsonNode c = created(prepare(approved()));
        String id = c.get("id").asString();
        assertThat(cancel(id, c.get("version").asLong() + 5, "x").status()).isEqualTo(409);
        JsonNode after = readAsSales("/api/contracts/" + id).body();
        assertThat(after.get("status").asString()).isEqualTo("DRAFT");
        assertThat(after.get("version").asLong()).isEqualTo(c.get("version").asLong());
    }

    @Test
    void cancelTwice() {
        JsonNode c = created(prepare(approved()));
        String id = c.get("id").asString();
        Resp first = cancel(id, c.get("version").asLong(), "x");
        assertThat(first.status()).isEqualTo(200);
        assertThat(cancel(id, first.body().get("version").asLong(), "again").status()).isEqualTo(409);
    }

    @Test
    void cancelUnknownContract() {
        assertThat(cancel(UUID.randomUUID().toString(), 0, "x").status()).isEqualTo(404);
    }

    @Test
    void cancelValidationBeforeLookup() {
        Resp r = call("POST", "/api/contracts/" + UUID.randomUUID() + "/cancel",
                "{\"version\":0,\"reason\":\"\"}", token("sales", "sales"));
        assertNames(r, "reason");
    }

    // ---- find ----

    @Test
    void pagingOutOfRange() {
        for (String q : List.of("size=101", "page=-1", "size=0")) {
            Resp r = readAsSales("/api/contracts?" + q);
            assertThat(r.status()).as(q).isEqualTo(400);
            assertThat(r.contentType()).contains("problem+json");
        }
    }

    @Test
    void newestFirst() {
        String customer = person(UUID.randomUUID().toString());
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            JsonNode c = created(prepare(app("APPROVED", customer, "24000.00", 48, "4800.00")));
            ids.add(c.get("id").asString());
        }
        // fixed clock makes created_at equal; force distinct values: first oldest, last newest
        for (int i = 0; i < 3; i++) {
            jdbc.update("update contract set created_at = ? where id = ?::uuid",
                    Timestamp.from(Instant.parse("2026-12-01T10:00:00Z").plusSeconds(60L * i)), ids.get(i));
        }
        Resp r = readAsSales("/api/contracts?customerId=" + customer);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        List<String> got = new ArrayList<>();
        r.body().get("items").forEach(n -> got.add(n.get("id").asString()));
        assertThat(got).containsExactly(ids.get(2), ids.get(1), ids.get(0));
        assertThat(r.body().get("items").get(0).has("schedule")).isFalse();
    }

    @Test
    void contractsOfAnApplication() {
        String a = approved();
        created(prepare(a));
        created(prepare(approved()));
        Resp r = readAsSales("/api/contracts?applicationId=" + a);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.body().get("items")).hasSize(1);
        assertThat(r.body().get("items").get(0).get("applicationId").asString()).isEqualTo(a);
    }

    @Test
    void badFilterAndIds() {
        assertThat(readAsSales("/api/contracts?status=BOGUS").status()).isEqualTo(400);
        assertThat(readAsSales("/api/contracts/not-a-uuid").status()).isEqualTo(400);
        assertThat(readAsSales("/api/contracts/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    // ---- access ----

    @Test
    void creditOfficerReadsButCannotPrepare() {
        assertThat(get("/api/contracts", "credit", "credit-officer").status()).isEqualTo(200);
        Resp r = call("POST", "/api/contracts", prepareBody(approved(), "30", 15000), token("credit", "credit-officer"));
        assertThat(r.status()).isEqualTo(403);
    }

    @Test
    void fleetManagerHasNoAccess() {
        assertThat(get("/api/contracts", "fleet", "fleet-manager").status()).isEqualTo(403);
    }

    @Test
    void accountantReadsAndInvalidPrepareIs403Not422() {
        assertThat(get("/api/contracts", "acc", "accountant").status()).isEqualTo(200);
        Resp r = call("POST", "/api/contracts", prepareBody(approved(), "60", 15000), token("acc", "accountant"));
        assertThat(r.status()).isEqualTo(403);
    }
}
