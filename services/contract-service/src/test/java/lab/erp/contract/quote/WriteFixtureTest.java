package lab.erp.contract.quote;

import java.nio.file.Files;
import java.nio.file.Path;
import lab.erp.contract.FixedClockConfig;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Writes the worked-example response to frontend/fixtures. Runs only with ERP_WRITE_FIXTURES=1; then run prettier. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, FixedClockConfig.class})
@EnabledIfEnvironmentVariable(named = "ERP_WRITE_FIXTURES", matches = "1")
class WriteFixtureTest {

    @LocalServerPort int port;

    @Test
    void writeWorkedExample() throws Exception {
        String body = RestClient.create("http://localhost:" + port).post().uri("/api/quotes")
                .header("Authorization", "Bearer " + TestJwt.token("sales", "sales"))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"listPrice\":24000.00,\"downPayment\":4800.00,\"termMonths\":48,\"residualPercent\":30,"
                        + "\"kmPerYear\":15000,\"startDate\":\"2027-01-01\"}")
                .retrieve().body(String.class);
        Path out = Path.of("../../frontend/fixtures/quote-worked-example.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, body);
    }
}
