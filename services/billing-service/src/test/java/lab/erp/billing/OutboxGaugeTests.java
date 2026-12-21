package lab.erp.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

/**
 * Scenario "Nothing to send" on billing-service (add-observability task 3.1). Pinned: gauge
 * {@code erp.outbox.unsent} -> Prometheus {@code erp_outbox_unsent} (design D8), one series, value 0.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.billing.job.cron=-")
@AutoConfigureMetrics
@Import({TestcontainersConfiguration.class, SettableClockConfig.class})
class OutboxGaugeTests {

    @LocalServerPort int port;

    List<Double> unsentSeries() {
        String body = RestClient.create("http://localhost:" + port).get().uri("/actuator/prometheus")
                .retrieve().body(String.class);
        return body.lines().filter(l -> l.startsWith("erp_outbox_unsent"))
                .map(l -> Double.parseDouble(l.substring(l.lastIndexOf(' ') + 1))).toList();
    }

    @Test
    void nothingToSend() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(unsentSeries()).as("erp_outbox_unsent series").containsExactly(0.0));
    }
}
