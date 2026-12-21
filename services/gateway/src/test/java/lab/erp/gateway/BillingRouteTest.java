package lab.erp.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
class BillingRouteTest {

    static final HttpServer CONTRACT = start();
    static final AtomicReference<String> seen = new AtomicReference<>();
    static final AtomicReference<String> authorization = new AtomicReference<>();
    static final AtomicReference<String> cookie = new AtomicReference<>();

    static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                seen.set(ex.getRequestMethod() + " " + ex.getRequestURI());
                authorization.set(ex.getRequestHeaders().getFirst("Authorization"));
                cookie.set(ex.getRequestHeaders().getFirst("Cookie"));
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

    static int closedPort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static SecurityMockServerConfigurers.OidcLoginMutator accountantUser(ApplicationContext ctx) {
        return SecurityMockServerConfigurers.mockOidcLogin().clientRegistration(TestAuth.appRegistration(ctx))
                .idToken(t -> t.claim("preferred_username", "accountant")
                        .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of("accountant"))))
                .userInfoToken(u -> u.claim("preferred_username", "accountant"))
                .authorities(new SimpleGrantedAuthority("ROLE_accountant"));
    }

    static WebTestClient signedInAccountant(ApplicationContext ctx) {
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", java.time.Instant.now().plusSeconds(300)));
        return TestAuth.secure(ctx).mutateWith(accountantUser(ctx));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("BILLING_SERVICE_URL", () -> "http://localhost:" + CONTRACT.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        CONTRACT.stop(0);
    }

    @Autowired
    ApplicationContext ctx;

    @BeforeEach
    void reset() {
        seen.set(null);
        authorization.set(null);
        cookie.set(null);
    }

    @Test
    void billingThroughTheGateway() {
        WebTestClient client = signedInAccountant(ctx);
        client.get().uri("/api/billing/invoices").cookie("ERP_SESSION", "abc").exchange().expectStatus().isOk();
        assertThat(seen.get()).isEqualTo("GET /api/billing/invoices");
        assertThat(authorization.get()).isEqualTo("Bearer user-token");
        assertThat(cookie.get()).isNull();

        String token = client.get().uri("/api/me").exchange().expectStatus().isOk()
                .returnResult(String.class).getResponseCookies().getFirst("XSRF-TOKEN").getValue();
        seen.set(null);
        authorization.set(null);
        cookie.set(null);
        client.post().uri("/api/billing/invoices/1/payments").cookie("ERP_SESSION", "abc")
                .cookie("XSRF-TOKEN", token).header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange().expectStatus().isOk();
        assertThat(seen.get()).isEqualTo("POST /api/billing/invoices/1/payments");
        assertThat(authorization.get()).isEqualTo("Bearer user-token");
        assertThat(cookie.get()).isNull();
    }

    @SpringBootTest
    @AutoConfigureWebTestClient
    @Import(TestAuth.Repo.class)
    static class Down {
        static final int PORT = closedPort();

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry r) {
            r.add("BILLING_SERVICE_URL", () -> "http://localhost:" + PORT);
        }

        @Autowired
        ApplicationContext ctx;

        @Test
        void billingServiceDown() {
            signedInAccountant(ctx).get().uri("/api/billing/invoices").exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        }
    }
}
