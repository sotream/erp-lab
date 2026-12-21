package lab.erp.contract.quote;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import lab.erp.contract.FixedClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lease-calculator scenarios through POST /api/quotes. Fixed clock: today is 2026-12-15, annual rate 0.0590.
 *
 * <p>Request fields: listPrice, downPayment, termMonths, residualPercent, kmPerYear, startDate (optional).
 * Response fields: residualValue, monthlyPayment, totalPayments, totalInterest, annualRate (string "0.0590"),
 * schedule[{number, dueDate, payment, interest, principal, balance}]; all amounts are JSON strings.
 * Errors: problem+json with errors[{field, message}].
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
class QuoteApiTests {

    record Resp(int status, String raw, JsonNode body) {}

    static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
    }

    Resp post(String json, String token) {
        var spec = http.method(HttpMethod.POST).uri("/api/quotes");
        if (token != null) spec.header("Authorization", "Bearer " + token);
        return spec.contentType(MediaType.APPLICATION_JSON).body(json).exchange((req, res) -> {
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

    Resp quote(String json) {
        return post(json, TestJwt.token("sales", "sales"));
    }

    static String req(String price, String down, int term, String residual, int km, String start) {
        return """
                {"listPrice":%s,"downPayment":%s,"termMonths":%d,"residualPercent":%s,"kmPerYear":%d%s}"""
                .formatted(price, down, term, residual, km, start == null ? "" : ",\"startDate\":\"" + start + "\"");
    }

    static String worked(String start) {
        return req("24000.00", "4800.00", 48, "30", 15000, start);
    }

    static JsonNode ok(Resp r) {
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return r.body();
    }

    static void assertNames(Resp r, String... fields) {
        assertThat(r.status()).as(r.raw()).isEqualTo(422);
        for (String f : fields) {
            assertThat(r.raw()).as("names " + f).contains("\"" + f + "\"");
        }
    }

    static void assertFalling(JsonNode q) {
        BigDecimal prev = null;
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode row : q.get("schedule")) {
            BigDecimal b = new BigDecimal(row.get("balance").asString());
            if (prev != null) assertThat(b).isLessThan(prev);
            prev = b;
            sum = sum.add(new BigDecimal(row.get("payment").asString()));
        }
        assertThat(sum).isEqualByComparingTo(new BigDecimal(q.get("totalPayments").asString()));
    }

    @Test
    void workedExample() {
        JsonNode q = ok(quote(worked("2027-01-01")));
        assertThat(q.get("residualValue").asString()).isEqualTo("7200.00");
        assertThat(q.get("monthlyPayment").asString()).isEqualTo("316.67");
        assertThat(q.get("totalPayments").asString()).isEqualTo("15200.24");
        assertThat(q.get("totalInterest").asString()).isEqualTo("3200.24");
        assertThat(q.get("annualRate").asString()).isEqualTo("0.0590");
        assertThat(q.get("schedule")).hasSize(48);
    }

    @Test
    void invalidInput() {
        assertNames(quote(req("24000.00", "4800.00", 6, "60", 12000, null)),
                "termMonths", "residualPercent", "kmPerYear");
    }

    @Test
    void numberRules() {
        assertNames(quote(req("-1.00", "10.005", 48, "30.5", 15000, null)),
                "listPrice", "downPayment", "residualPercent");
    }

    @Test
    void equalToTheListPrice() {
        assertNames(quote(req("24000.00", "16800.00", 48, "30", 15000, null)), "downPayment");
    }

    @Test
    void wholePricePaidDown() {
        assertNames(quote(req("24000.00", "24000.00", 48, "0", 15000, null)), "downPayment");
    }

    @Test
    void noResidual() {
        JsonNode q = ok(quote(req("24000.00", "4800.00", 48, "0", 15000, "2027-01-01")));
        assertThat(q.get("monthlyPayment").asString()).isEqualTo("450.03");
        assertThat(q.get("schedule").get(47).get("payment").asString()).isEqualTo("450.18");
        assertThat(q.get("totalPayments").asString()).isEqualTo("21601.59");
        assertThat(q.get("totalInterest").asString()).isEqualTo("2401.59");
    }

    @Test
    void firstAndLastRow() {
        JsonNode s = ok(quote(worked("2027-01-01"))).get("schedule");
        JsonNode first = s.get(0);
        assertThat(first.get("number").asInt()).isEqualTo(1);
        assertThat(first.get("dueDate").asString()).isEqualTo("2027-02-01");
        assertThat(first.get("interest").asString()).isEqualTo("94.40");
        assertThat(first.get("principal").asString()).isEqualTo("222.27");
        assertThat(first.get("balance").asString()).isEqualTo("18977.73");
        JsonNode last = s.get(47);
        assertThat(last.get("number").asInt()).isEqualTo(48);
        assertThat(last.get("dueDate").asString()).isEqualTo("2031-01-01");
        assertThat(last.get("payment").asString()).isEqualTo("316.75");
        assertThat(last.get("balance").asString()).isEqualTo("7200.00");
    }

    @Test
    void endOfMonth() {
        JsonNode s = ok(quote(worked("2027-01-31"))).get("schedule");
        assertThat(s.get(0).get("dueDate").asString()).isEqualTo("2027-02-28");
        assertThat(s.get(1).get("dueDate").asString()).isEqualTo("2027-03-31");
        assertThat(s.get(12).get("dueDate").asString()).isEqualTo("2028-02-29");
    }

    @Test
    void defaultStartDate() {
        JsonNode s = ok(quote(worked(null))).get("schedule");
        assertThat(s.get(0).get("dueDate").asString()).isEqualTo("2027-02-01");
    }

    @Test
    void startDateInThePast() {
        assertNames(quote(worked("2026-12-01")), "startDate");
    }

    @Test
    void balancesOnlyFall() {
        assertFalling(ok(quote(worked(null))));
        assertFalling(ok(quote(req("24000.00", "4800.00", 12, "0", 15000, null))));
        assertFalling(ok(quote(req("24000.00", "4800.00", 60, "50", 15000, null))));
    }

    @Test
    void fleetManagerCannotQuote() {
        assertThat(post(worked(null), TestJwt.token("fleet", "fleet")).status()).isEqualTo(403);
    }

    @Test
    void missingTokenIs401() {
        assertThat(post(worked(null), null).status()).isEqualTo(401);
    }
}
