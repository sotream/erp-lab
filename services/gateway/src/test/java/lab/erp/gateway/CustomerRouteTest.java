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
class CustomerRouteTest {

    static final HttpServer CUSTOMER = start();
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

    static SecurityMockServerConfigurers.OidcLoginMutator salesUser(ApplicationContext ctx) {
        return SecurityMockServerConfigurers.mockOidcLogin().clientRegistration(TestAuth.appRegistration(ctx))
                .idToken(t -> t.claim("preferred_username", "sales")
                        .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of("sales"))))
                .userInfoToken(u -> u.claim("preferred_username", "sales"))
                .authorities(new SimpleGrantedAuthority("ROLE_sales"));
    }

    static WebTestClient signedInSales(ApplicationContext ctx) {
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", java.time.Instant.now().plusSeconds(300)));
        return TestAuth.secure(ctx).mutateWith(salesUser(ctx));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CUSTOMER_SERVICE_URL", () -> "http://localhost:" + CUSTOMER.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        CUSTOMER.stop(0);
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
    void customerListThroughTheGateway() {
        signedInSales(ctx).get().uri("/api/customers").cookie("ERP_SESSION", "abc").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.items").isArray();
        assertThat(seen.get()).isEqualTo("GET /api/customers");
        assertThat(authorization.get()).isEqualTo("Bearer user-token");
        assertThat(cookie.get()).isNull();
    }

    @Test
    void applicationListThroughTheGateway() {
        signedInSales(ctx).get().uri("/api/applications").cookie("ERP_SESSION", "abc").exchange()
                .expectStatus().isOk();
        assertThat(seen.get()).isEqualTo("GET /api/applications");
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
            r.add("CUSTOMER_SERVICE_URL", () -> "http://localhost:" + PORT);
        }

        @Autowired
        ApplicationContext ctx;

        @Test
        void customerServiceDown() {
            signedInSales(ctx).get().uri("/api/customers").exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        }
    }
}
