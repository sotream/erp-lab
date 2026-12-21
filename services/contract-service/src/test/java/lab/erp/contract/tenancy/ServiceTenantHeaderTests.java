package lab.erp.contract.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import lab.erp.contract.TestcontainersConfiguration;
import lab.erp.contract.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

/**
 * Spec tenant-events "No fixed tenant for service calls": a token with the role billing-service and no tenant claim
 * names its tenant in X-Tenant-Id; nobody else may. A missing or malformed header means 403.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
class ServiceTenantHeaderTests {

    @LocalServerPort int port;

    int get(String token, String tenantHeader) {
        var spec = RestClient.create("http://localhost:" + port).get().uri("/api/contracts/" + UUID.randomUUID())
                .header("Authorization", "Bearer " + token);
        if (tenantHeader != null) spec.header("X-Tenant-Id", tenantHeader);
        return spec.exchange((req, res) -> res.getStatusCode().value());
    }

    String billing() { return TestJwt.withoutTenant("service-account-erp-billing", "billing-service"); }

    @Test
    void serviceTokenWithoutTenantUsesTheHeader() {
        assertThat(get(billing(), "beta")).as("tenant accepted, thing not found").isEqualTo(404);
    }

    @Test
    void serviceTokenWithoutAValidHeaderGets403() {
        assertThat(get(billing(), null)).isEqualTo(403);
        for (String bad : new String[] {"", "BETA", "a b", "-x", "a".repeat(64)}) {
            assertThat(get(billing(), bad)).as("header '%s'", bad).isEqualTo(403);
        }
    }

    @Test
    void headerFromAnyOtherTokenIsNotTrusted() {
        assertThat(get(TestJwt.withoutTenant("sales", "sales", "fleet-manager", "admin"), "beta")).isEqualTo(403);
        assertThat(get(TestJwt.forTenant("acme", "svc", "billing-service"), "BETA")).isEqualTo(404);
    }
}
