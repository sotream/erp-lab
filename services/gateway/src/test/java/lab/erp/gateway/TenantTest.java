package lab.erp.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** ADR 0023, spec tenant-identity: the tenant_id claim is checked, shown on /api/me, passed on and logged. */
@SpringBootTest
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
@ExtendWith(OutputCaptureExtension.class)
class TenantTest {

    static final AtomicReference<String> tenantHeaderSeen = new AtomicReference<>();
    static final AtomicReference<String> calls = new AtomicReference<>();

    static final HttpServer FLEET = start();

    static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                calls.set(ex.getRequestURI().toString());
                tenantHeaderSeen.set(String.valueOf(ex.getRequestHeaders().get("X-Tenant-Id")));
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
        r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + FLEET.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        FLEET.stop(0);
    }

    @Autowired
    ApplicationContext ctx;

    @BeforeEach
    void reset() {
        tenantHeaderSeen.set(null);
        calls.set(null);
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", Instant.now().plusSeconds(300)));
    }

    /** A fleet manager whose tenant_id claim is the given value; null leaves the claim out. */
    WebTestClient userOf(Object tenantClaim) {
        return TestAuth.secure(ctx).mutateWith(SecurityMockServerConfigurers.mockOidcLogin()
                .clientRegistration(TestAuth.appRegistration(ctx))
                .idToken(t -> {
                    t.claim("preferred_username", "fleet").claim("name", "Fleet Manager")
                            .claim("realm_access", Map.of("roles", List.of("fleet-manager")));
                    if (tenantClaim != null) t.claim("tenant_id", tenantClaim);
                })
                .authorities(new SimpleGrantedAuthority("ROLE_fleet-manager")));
    }

    @Test
    void knownTenant_meShowsIdAndName() {
        userOf("beta").get().uri("/api/me").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.tenant.id").isEqualTo("beta")
                .jsonPath("$.tenant.name").isEqualTo("Beta Fleet");
    }

    @Test
    void knownTenant_isPassedToTheServiceReplacingAClientHeader() {
        userOf("acme").get().uri("/api/fleet/vehicles").header("X-Tenant-Id", "beta").exchange()
                .expectStatus().isOk();
        assertThat(tenantHeaderSeen.get()).isEqualTo("[acme]");
    }

    @Test
    void missingClaim_is403ProblemJsonAndReachesNoService() {
        userOf(null).get().uri("/api/fleet/vehicles").exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(calls.get()).isNull();
    }

    @Test
    void missingClaim_meIs403() {
        userOf(null).get().uri("/api/me").exchange().expectStatus().isForbidden();
    }

    @Test
    void unknownTenant_is403() {
        userOf("ghost").get().uri("/api/fleet/vehicles").exchange().expectStatus().isForbidden();
        assertThat(calls.get()).isNull();
    }

    @Test
    void blankOrNonStringClaim_is403() {
        userOf("").get().uri("/api/me").exchange().expectStatus().isForbidden();
        userOf(List.of("acme")).get().uri("/api/me").exchange().expectStatus().isForbidden();
    }

    @Test
    void anonymous_stays401NotTenant403() {
        TestAuth.secure(ctx).get().uri("/api/me").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void accessLineCarriesTheTenant(CapturedOutput output) throws Exception {
        userOf("beta").get().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end && !output.getAll().contains("tenant=beta")) Thread.sleep(50);
        assertThat(output.getAll()).contains("lab.erp.gateway.access").contains("tenant=beta");
    }
}
