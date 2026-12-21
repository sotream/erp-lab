package lab.erp.contract.quote;

import static org.assertj.core.api.Assertions.assertThat;

import lab.erp.contract.FixedClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Response fields as in {@link QuoteApiTests}. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.contracts.annual-rate=0")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
class ZeroRateQuoteTests {

    @LocalServerPort int port;

    @Test
    void zeroRate() {
        var res = RestClient.create("http://localhost:" + port).post().uri("/api/quotes")
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales"))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"listPrice\":12000.00,\"downPayment\":0.00,\"termMonths\":12,\"residualPercent\":0,\"kmPerYear\":15000}")
                .exchange((rq, rs) -> new String(rs.getBody().readAllBytes()));
        var q = JsonMapper.builder().build().readTree(res);
        assertThat(q.path("monthlyPayment").asString()).as(res).isEqualTo("1000.00");
        assertThat(q.path("totalInterest").asString()).as(res).isEqualTo("0.00");
    }
}
