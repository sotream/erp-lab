package lab.erp.customer.customer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lab.erp.customer.FixedClockConfig;
import lab.erp.customer.TestcontainersConfiguration;
import lab.erp.customer.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class CustomerApiTests {

    record Resp(int status, String contentType, String location, String raw, JsonNode body) {}

    static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    RestClient http;

    @BeforeEach
    void setUp() {
        try {
            jdbc.update("delete from customer");
        } catch (DataAccessException tableNotBuiltYet) {
            // the table arrives with V1; until then tests must fail on their assertions
        }
        http = RestClient.create("http://localhost:" + port);
    }

    // ---- helpers ----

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
            return new Resp(res.getStatusCode().value(), ct == null ? "" : ct.toString(),
                    res.getHeaders().getFirst("Location"), text, node);
        });
    }

    static String sales() { return TestJwt.token("sales", "sales"); }

    Resp post(String json) { return call("POST", "/api/customers", json, sales()); }
    Resp get(String path) { return call("GET", path, null, sales()); }

    /** Search with a literal q; the template variable makes RestClient encode it exactly once. */
    Resp search(String q) {
        return http.get().uri("/api/customers?q={q}", q).header("Authorization", "Bearer " + sales())
                .exchange((req, res) -> {
                    String text = new String(res.getBody().readAllBytes());
                    return new Resp(res.getStatusCode().value(), "", null, text, JSON.readTree(text));
                });
    }

    static String person(String first, String last, String dob, String email) {
        return "{\"kind\":\"PERSON\",\"firstName\":\"%s\",\"lastName\":\"%s\",\"dateOfBirth\":\"%s\",\"email\":\"%s\"}"
                .formatted(first, last, dob, email);
    }

    static String company(String name, String regNo, String email) {
        return "{\"kind\":\"COMPANY\",\"companyName\":\"%s\",\"registrationNumber\":\"%s\",\"email\":\"%s\"}"
                .formatted(name, regNo, email);
    }

    static final String OLENA = person("Olena", "Koval", "1990-04-12", "olena@example.com");
    static final String NORDLICHT = company("Nordlicht Logistik GmbH", "HRB 123456", "fleet@nordlicht.example");

    void assertProblem(Resp r, int status) {
        assertThat(r.status()).isEqualTo(status);
        assertThat(r.contentType()).startsWith("application/problem+json");
    }

    /** Problem body mentions the field, anywhere (errors array, property, detail). */
    void assertNames(Resp r, String... fields) {
        for (String f : fields) assertThat(r.raw()).contains(f);
    }

    List<String> names(Resp page) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : page.body().get("items")) {
            out.add(n.has("companyName") && !n.get("companyName").isNull()
                    ? n.get("companyName").asText()
                    : n.get("firstName").asText() + " " + n.get("lastName").asText());
        }
        return out;
    }

    // ---- Register a customer ----

    @Test
    void registerAPerson() {
        Resp r = post(OLENA);
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.location()).contains("/api/customers/");
        JsonNode b = r.body();
        assertThat(b.get("kind").asText()).isEqualTo("PERSON");
        assertThat(b.get("firstName").asText()).isEqualTo("Olena");
        assertThat(b.get("lastName").asText()).isEqualTo("Koval");
        assertThat(b.get("dateOfBirth").asText()).isEqualTo("1990-04-12");
        assertThat(b.get("email").asText()).isEqualTo("olena@example.com");
        assertThat(b.get("id").asText()).isNotBlank();
        assertThat(b.get("registeredAt").asText()).isNotBlank();
    }

    @Test
    void registerACompany() {
        Resp r = post(NORDLICHT);
        assertThat(r.status()).isEqualTo(201);
        JsonNode b = r.body();
        assertThat(b.get("kind").asText()).isEqualTo("COMPANY");
        assertThat(b.get("companyName").asText()).isEqualTo("Nordlicht Logistik GmbH");
        assertThat(b.get("registrationNumber").asText()).isEqualTo("HRB 123456");
        assertThat(b.get("email").asText()).isEqualTo("fleet@nordlicht.example");
    }

    // ---- Validation ----

    @Test
    void underagePerson() {
        // fixed today is 2026-11-27: born 2008-11-28 is 17, born 2008-11-27 is exactly 18
        Resp r = post(person("Max", "Young", "2008-11-28", "max@example.com"));
        assertProblem(r, 422);
        assertNames(r, "dateOfBirth");
        assertThat(post(person("Max", "Young", "2008-11-27", "max@example.com")).status()).isEqualTo(201);
    }

    @Test
    void bornBefore1900() {
        Resp r = post(person("Old", "Timer", "1899-12-31", "old@example.com"));
        assertProblem(r, 422);
        assertNames(r, "dateOfBirth");
    }

    @Test
    void missingAndMalformedFields() {
        Resp r = post(person("Olena", "", "1990-04-12", "not-an-email"));
        assertProblem(r, 422);
        assertNames(r, "lastName", "email");
    }

    @Test
    void mixedKinds() {
        Resp r = post("{\"kind\":\"COMPANY\",\"companyName\":\"Acme\",\"registrationNumber\":\"HRB 1\","
                + "\"email\":\"acme@example.com\",\"dateOfBirth\":\"1990-04-12\"}");
        assertProblem(r, 422);
        assertNames(r, "dateOfBirth");
    }

    // ---- Registered once ----

    @Test
    void duplicateEmail() {
        assertThat(post(OLENA).status()).isEqualTo(201);
        Resp r = post(person("Other", "Person", "1985-01-01", "OLENA@example.com"));
        assertProblem(r, 409);
        assertThat(get("/api/customers?q=example.com").body().get("total").asInt()).isEqualTo(1);
    }

    @Test
    void parallelDuplicates() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Resp>> fs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            fs.add(pool.submit(() -> {
                go.await();
                return post(OLENA);
            }));
        }
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (Future<Resp> f : fs) codes.add(f.get().status());
        pool.shutdown();
        assertThat(codes).containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void duplicateRegistrationNumber() {
        assertThat(post(NORDLICHT).status()).isEqualTo(201);
        Resp r = post(company("Other GmbH", "hrb123456", "other@example.com"));
        assertProblem(r, 409);
    }

    // ---- Find ----

    @Test
    void findCustomerById() {
        Resp created = post(OLENA);
        Resp r = get("/api/customers/" + created.body().get("id").asText());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("email").asText()).isEqualTo("olena@example.com");
    }

    @Test
    void unknownCustomer() {
        Resp r = get("/api/customers/019a0000-0000-7000-8000-000000000000");
        assertProblem(r, 404);
    }

    @Test
    void idThatIsNotAUuid() {
        assertProblem(get("/api/customers/not-a-uuid"), 400);
    }

    @Test
    void listOrderedByNameThenId() {
        post(person("Zoe", "Adler", "1990-01-01", "zoe@example.com"));
        post(company("Mango GmbH", "HRB 2", "mango@example.com"));
        post(person("Anna", "Bauer", "1990-01-01", "anna@example.com"));
        Resp r = get("/api/customers");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("page").asInt()).isZero();
        assertThat(r.body().get("size").asInt()).isEqualTo(20);
        assertThat(r.body().get("total").asInt()).isEqualTo(3);
        // sort key: company name, or "last first", lower-cased
        assertThat(names(r)).containsExactly("Zoe Adler", "Anna Bauer", "Mango GmbH");
    }

    @Test
    void searchByPartOfAName() {
        post(OLENA);
        post(NORDLICHT);
        post(person("Ivan", "Petrenko", "1980-02-02", "ivan@example.com"));
        Resp r = get("/api/customers?q=KOV");
        assertThat(r.status()).isEqualTo(200);
        assertThat(names(r)).containsExactly("Olena Koval");
        assertThat(r.body().get("total").asInt()).isEqualTo(1);
    }

    @Test
    void wildcardsAreLiteral() {
        post(OLENA);
        post(company("100% Leasing GmbH", "HRB 9", "pct@example.com"));
        post(company("Under_score GmbH", "HRB 8", "us@example.com"));
        Resp pct = search("%");
        assertThat(pct.status()).isEqualTo(200);
        assertThat(names(pct)).containsExactly("100% Leasing GmbH");
        Resp us = search("_");
        assertThat(names(us)).containsExactly("Under_score GmbH");
    }

    @Test
    void pagingOutOfRange() {
        assertProblem(get("/api/customers?size=500"), 400);
        assertProblem(get("/api/customers?size=0"), 400);
        assertProblem(get("/api/customers?page=-1"), 400);
    }

    // ---- Errors keep data out ----

    @Test
    void duplicateDoesNotRevealTheExistingCustomer() {
        post(OLENA);
        Resp r = post(person("Secret", "Newcomer", "1985-05-05", "olena@example.com"));
        assertProblem(r, 409);
        String raw = r.raw().toLowerCase();
        for (String s : List.of("olena", "koval", "1990-04-12", "secret", "newcomer", "1985-05-05")) {
            assertThat(raw).doesNotContain(s);
        }
    }

    @Test
    void blankEmail() {
        for (String email : List.of("", "   ")) {
            Resp r = post(person("Olena", "Koval", "1990-04-12", email));
            assertProblem(r, 422);
            assertNames(r, "email");
        }
    }

    @Test
    void duplicateDoesNotRevealTheExistingCustomerInLogs(CapturedOutput output) {
        post(OLENA);
        Resp r = post(person("Secret", "Newcomer", "1985-05-05", "olena@example.com"));
        assertProblem(r, 409);
        String log = output.getAll().toLowerCase();
        assertThat(log).doesNotContain("olena@example.com").doesNotContain("koval").doesNotContain("newcomer");
    }

    // ---- Access by role ----

    @Test
    void creditOfficerReadsButCannotRegister() {
        String credit = TestJwt.token("credit", "credit-officer");
        assertThat(call("GET", "/api/customers", null, credit).status()).isEqualTo(200);
        assertThat(call("POST", "/api/customers", OLENA, credit).status()).isEqualTo(403);
    }

    @Test
    void fleetManagerHasNoAccess() {
        assertThat(call("GET", "/api/customers", null, TestJwt.token("fleet", "fleet-manager")).status())
                .isEqualTo(403);
    }

    @Test
    void forbiddenBeforeInvalid() {
        String accountant = TestJwt.token("accountant", "accountant");
        Resp r = call("POST", "/api/customers", person("", "", "2020-01-01", "bad"), accountant);
        assertThat(r.status()).isEqualTo(403);
    }

    @Test
    void noTokenIs401() {
        assertThat(call("GET", "/api/customers", null, null).status()).isEqualTo(401);
        assertThat(call("POST", "/api/customers", OLENA, null).status()).isEqualTo(401);
    }
}
