package lab.erp.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** api-gateway scenarios: token relay, cookie removal, refresh and failed refresh. */
@SpringBootTest
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
class TokenRelayTest {

    static final AtomicReference<String> authorization = new AtomicReference<>();
    static final AtomicReference<String> cookie = new AtomicReference<>();
    static final AtomicInteger tokenCalls = new AtomicInteger();
    static volatile boolean refreshWorks = true;

    static final HttpServer FLEET = serve("/", ex -> {
        authorization.set(ex.getRequestHeaders().getFirst("Authorization"));
        cookie.set(ex.getRequestHeaders().getFirst("Cookie"));
        reply(ex, 200, "{\"items\":[]}");
    });

    static final HttpServer TOKEN = serve("/token", ex -> {
        tokenCalls.incrementAndGet();
        ex.getRequestBody().readAllBytes();
        if (refreshWorks) {
            reply(ex, 200, "{\"access_token\":\"new-token\",\"refresh_token\":\"refresh-2\","
                    + "\"token_type\":\"Bearer\",\"expires_in\":300}");
        } else {
            reply(ex, 400, "{\"error\":\"invalid_grant\"}");
        }
    });

    interface Handler { void handle(HttpExchange ex) throws IOException; }

    static HttpServer serve(String path, Handler h) {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext(path, ex -> {
                try {
                    h.handle(ex);
                } finally {
                    ex.close();
                }
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void reply(HttpExchange ex, int status, String json) throws IOException {
        byte[] out = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, out.length);
        ex.getResponseBody().write(out);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + FLEET.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        FLEET.stop(0);
        TOKEN.stop(0);
    }

    @Autowired
    org.springframework.context.ApplicationContext ctx;

    @Autowired
    WebTestClient client;

    WebTestClient signedIn() {
        return TestAuth.secure(ctx).mutateWith(TestAuth.fleetUser(ctx));
    }

    String tokenUri() {
        return "http://localhost:" + TOKEN.getAddress().getPort() + "/token";
    }

    @BeforeEach
    void reset() {
        authorization.set(null);
        cookie.set(null);
        tokenCalls.set(0);
        refreshWorks = true;
        TestAuth.CLIENTS.clear();
    }

    @Test
    void tokenRelayed_serviceReceivesBearerTokenAndNoSessionCookie() {
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", Instant.now().plusSeconds(300)));
        signedIn().get().uri("/api/fleet/vehicles").cookie("ERP_SESSION", "abc").cookie("other", "x")
                .exchange().expectStatus().isOk();
        assertThat(authorization.get()).isEqualTo("Bearer user-token");
        assertThat(cookie.get()).isNull();
    }

    @Test
    void tokenRefreshed_callSucceedsAndServiceReceivesNewToken() {
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.registration(tokenUri()), "old-token", Instant.now().minusSeconds(600)));
        signedIn().get().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();
        assertThat(tokenCalls.get()).isEqualTo(1);
        assertThat(authorization.get()).isEqualTo("Bearer new-token");
    }

    @Test
    void failedRefresh_apiCallGets401NotA5xx() {
        refreshWorks = false;
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.registration(tokenUri()), "old-token", Instant.now().minusSeconds(600)));
        signedIn().get().uri("/api/fleet/vehicles").exchange().expectStatus().isUnauthorized();
        assertThat(authorization.get()).isNull();
    }
}
