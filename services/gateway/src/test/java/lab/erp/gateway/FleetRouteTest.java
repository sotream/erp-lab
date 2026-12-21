package lab.erp.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
class FleetRouteTest {

    static final HttpServer FLEET = start();
    static final AtomicReference<String> seen = new AtomicReference<>();

    static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " " + body);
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

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + FLEET.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        FLEET.stop(0);
    }

    @Autowired
    org.springframework.context.ApplicationContext ctx;

    WebTestClient client;

    @BeforeEach
    void reset() {
        seen.set(null);
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token",
                java.time.Instant.now().plusSeconds(300)));
        client = TestAuth.secure(ctx).mutateWith(TestAuth.fleetUser(ctx));
    }

    @Test
    void requestForwarded() {
        client.get().uri("/api/fleet/vehicles?status=IN_STOCK").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.items").isArray();
        assertThat(seen.get()).isEqualTo("GET /api/fleet/vehicles?status=IN_STOCK ");
    }

    @Test
    void otherPathsUnaffected() {
        client.get().uri("/api/unknown/x").exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(seen.get()).isNull();
    }

    @SpringBootTest
    @AutoConfigureWebTestClient
    @Import(TestAuth.Repo.class)
    static class Down {
        static final int PORT = closedPort();

        @DynamicPropertySource
        static void props(DynamicPropertyRegistry r) {
            r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + PORT);
        }

        @Autowired
        org.springframework.context.ApplicationContext ctx;

        @Test
        void fleetServiceDown() {
            TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                    TestAuth.appRegistration(ctx), "user-token",
                    java.time.Instant.now().plusSeconds(300)));
            TestAuth.secure(ctx).mutateWith(TestAuth.fleetUser(ctx)).get().uri("/api/fleet/vehicles").exchange()
                    .expectStatus().isEqualTo(503)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        }
    }
}
