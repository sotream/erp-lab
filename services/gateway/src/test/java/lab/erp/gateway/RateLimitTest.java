package lab.erp.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.WebFilter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec: openspec/changes/harden-platform/specs/rate-limits/spec.md. Each nested class is one Spring context (the
 * limits are properties); test names are the scenario names. Buckets live as long as the context, so every test uses
 * its own user subject and client address.
 */
class RateLimitTest {

    static final Instant T = Instant.parse("2030-01-01T00:00:00Z");
    static final String BODY = "{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429}";
    static final String SHELL = "http://localhost:3000";

    /** What reached fleet-service, as "METHOD uri". */
    static final List<String> SEEN = new CopyOnWriteArrayList<>();
    static final HttpServer FLEET = startStub();
    static final AtomicInteger SEQ = new AtomicInteger();

    static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                ex.getRequestBody().readAllBytes();
                SEEN.add(ex.getRequestMethod() + " " + ex.getRequestURI());
                byte[] out = "{\"items\":[]}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            s.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> s.stop(0)));
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A clock the test moves; a primary bean so it replaces the gateway's own. */
    static final class MutableClock extends Clock {
        volatile Instant now = T;

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final MutableClock CLOCK = new MutableClock();

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }

        /** Gives a request a connection address: header "X-Test-Remote" = "host:port" (MockServer has none). */
        @Bean
        WebFilter testRemoteAddress() {
            return new TestRemote();
        }
    }

    static final class TestRemote implements WebFilter, Ordered {
        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public reactor.core.publisher.Mono<Void> filter(org.springframework.web.server.ServerWebExchange ex,
                org.springframework.web.server.WebFilterChain chain) {
            String v = ex.getRequest().getHeaders().getFirst("X-Test-Remote");
            if (v == null) {
                return chain.filter(ex);
            }
            int c = v.lastIndexOf(':');
            var addr = new InetSocketAddress(v.substring(0, c), Integer.parseInt(v.substring(c + 1)));
            var req = new org.springframework.http.server.reactive.ServerHttpRequestDecorator(ex.getRequest()) {
                @Override
                public InetSocketAddress getRemoteAddress() {
                    return addr;
                }
            };
            return chain.filter(ex.mutate().request(req).build());
        }
    }

    abstract static class Base {
        @DynamicPropertySource
        static void props(DynamicPropertyRegistry r) {
            r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + FLEET.getAddress().getPort());
        }

        @Autowired
        org.springframework.context.ApplicationContext ctx;

        @BeforeEach
        void reset() {
            SEEN.clear();
            CLOCK.now = T;
            TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                    TestAuth.appRegistration(ctx), "user-token", Instant.now().plusSeconds(300)));
        }

        String uniqueSubject(String base) {
            return base + "-" + SEQ.incrementAndGet();
        }

        /** A distinct IPv4 address per call. */
        String uniqueIp() {
            return "198.51.100." + SEQ.incrementAndGet();
        }

        /** A signed-in session: same subject means same Keycloak user; the user name spelling is free. */
        WebTestClient session(String subject, String userName) {
            var login = SecurityMockServerConfigurers.mockOidcLogin().clientRegistration(TestAuth.appRegistration(ctx))
                    .idToken(t -> t.subject(subject).claim("preferred_username", userName)
                            .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of("fleet-manager", "admin"))))
                    .userInfoToken(u -> u.claim("preferred_username", userName))
                    .authorities(new SimpleGrantedAuthority("ROLE_fleet-manager"),
                            new SimpleGrantedAuthority("ROLE_admin"));
            return TestAuth.secure(ctx).mutateWith(login);
        }

        WebTestClient.ResponseSpec write(WebTestClient c, String method, String origin) {
            WebTestClient.RequestBodySpec spec = c.method(org.springframework.http.HttpMethod.valueOf(method))
                    // an absolute URI on another port makes the shell origin a cross-origin request
                    .uri((origin == null ? "" : "http://localhost") + (method.equals("POST") ? "/api/fleet/vehicles" : "/api/fleet/vehicles/1"));
            spec = spec.cookie("XSRF-TOKEN", "csrf-test").header("X-XSRF-TOKEN", "csrf-test")
                    .contentType(MediaType.APPLICATION_JSON);
            if (origin != null) {
                spec = spec.header(HttpHeaders.ORIGIN, origin);
            }
            return spec.bodyValue("{}").exchange();
        }

        WebTestClient.ResponseSpec write(WebTestClient c) {
            return write(c, "POST", null);
        }

        void assertSent(WebTestClient.ResponseSpec r) {
            r.expectStatus().isOk();
        }

        void assertLimited(WebTestClient.ResponseSpec r) {
            r.expectStatus().isEqualTo(429)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        }

        WebTestClient.ResponseSpec signIn(String path, String remote, String xff) {
            var req = TestAuth.secure(ctx).get().uri(SHELL + path);
            if (remote != null) {
                req = req.header("X-Test-Remote", remote);
            }
            if (xff != null) {
                req = req.header("X-Forwarded-For", xff);
            }
            return req.exchange();
        }

        void assertRedirectsToKeycloak(WebTestClient.ResponseSpec r) {
            var res = r.expectStatus().is3xxRedirection().returnResult(String.class);
            assertThat(res.getResponseHeaders().getFirst(HttpHeaders.LOCATION)).contains("client_id=erp-gateway");
        }
    }

    static final String AUTH = "/oauth2/authorization/keycloak";
    static final String CODE = "/login/oauth2/code/keycloak?code=x&state=y";

    // ---- capacity 2, period 60 s ----

    @SpringBootTest(properties = {
            "erp.rate-limit.writes.capacity=2", "erp.rate-limit.writes.period=60s",
            "erp.rate-limit.sign-in.capacity=2", "erp.rate-limit.sign-in.period=60s"})
    @AutoConfigureWebTestClient
    @Import({TestAuth.Repo.class, Config.class})
    static class Limits extends Base {

        @Test
        void withinTheLimit() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            assertSent(write(fleet));
            assertSent(write(fleet));
            assertThat(SEEN).hasSize(2).allMatch(s -> s.startsWith("POST /api/fleet/vehicles"));
        }

        @Test
        void overTheLimit() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            SEEN.clear();
            assertLimited(write(fleet));
            assertThat(SEEN).isEmpty();
        }

        @Test
        void allowanceRefillsOverTime() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            SEEN.clear();
            CLOCK.now = T.plusSeconds(30);
            assertSent(write(fleet));
            assertLimited(write(fleet));
            assertThat(SEEN).hasSize(1);
        }

        @Test
        void methodsShareOneAllowance() {
            var admin = session(uniqueSubject("admin"), "admin");
            assertSent(write(admin, "PUT", null));
            assertSent(write(admin, "DELETE", null));
            assertLimited(write(admin, "PATCH", null));
            assertThat(SEEN).hasSize(2);
        }

        @Test
        void readsAreNeverLimited() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            assertLimited(write(fleet));
            SEEN.clear();
            fleet.get().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();
            fleet.head().uri("/api/fleet/vehicles").exchange().expectStatus().isOk();
            fleet.options().uri("/api/fleet/vehicles").header(HttpHeaders.ORIGIN, SHELL)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET").exchange()
                    .expectStatus().value(s -> assertThat(s).isNotEqualTo(429));
            assertThat(SEEN).contains("GET /api/fleet/vehicles", "HEAD /api/fleet/vehicles");
        }

        @Test
        void usersAreLimitedSeparately() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            var admin = session(uniqueSubject("admin"), "admin");
            write(fleet);
            write(fleet);
            assertLimited(write(fleet));
            SEEN.clear();
            assertSent(write(admin));
            assertThat(SEEN).hasSize(1);
        }

        @Test
        void sessionsOfOneUserShareTheAllowance() {
            String sub = uniqueSubject("fleet");
            var first = session(sub, "fleet");
            var second = session(sub, "Fleet"); // other session, other spelling of the user name
            assertSent(write(first));
            assertSent(write(second));
            SEEN.clear();
            assertLimited(write(first));
            assertThat(SEEN).isEmpty();
        }

        @Test
        void refusedRequestsUseNoAllowance() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            fleet.post().uri("/api/fleet/vehicles").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                    .exchange().expectStatus().isForbidden();
            assertSent(write(fleet));
            assertSent(write(fleet));
            assertThat(SEEN).hasSize(2);
        }

        @Test
        void unauthenticatedWritesAreNotCounted() {
            for (int i = 0; i < 3; i++) {
                TestAuth.secure(ctx).post().uri("/api/fleet/vehicles")
                        .cookie("XSRF-TOKEN", "csrf-test").header("X-XSRF-TOKEN", "csrf-test")
                        .contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange()
                        .expectStatus().isUnauthorized()
                        .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            }
            assertThat(SEEN).isEmpty();
        }

        @Test
        void overTheSignInLimit() {
            String ip = uniqueIp() + ":50000";
            assertRedirectsToKeycloak(signIn(AUTH, ip, null));
            assertRedirectsToKeycloak(signIn(AUTH, ip, null));
            signIn(AUTH, ip, null).expectStatus().isEqualTo(429).expectHeader().doesNotExist(HttpHeaders.LOCATION);
        }

        @Test
        void callbackCountsToo() {
            String ip = uniqueIp() + ":50000";
            signIn(AUTH, ip, null);
            signIn(AUTH, ip, null);
            signIn(CODE, ip, null).expectStatus().isEqualTo(429);
        }

        @Test
        void addressesAreLimitedSeparately() {
            String a = uniqueIp() + ":50000";
            String b = uniqueIp() + ":50000";
            signIn(AUTH, a, null);
            signIn(AUTH, a, null);
            signIn(AUTH, a, null).expectStatus().isEqualTo(429);
            assertRedirectsToKeycloak(signIn(AUTH, b, null));
        }

        @Test
        void portDoesNotSplitAnAddress() {
            String ip = uniqueIp();
            signIn(AUTH, ip + ":50001", null).expectStatus().is3xxRedirection();
            signIn(AUTH, ip + ":50002", null).expectStatus().is3xxRedirection();
            signIn(AUTH, ip + ":50003", null).expectStatus().isEqualTo(429);
        }

        @Test
        void otherPathsDoNotCount() {
            String ip = uniqueIp() + ":50000";
            var fleet = session(uniqueSubject("fleet"), "fleet");
            for (int i = 0; i < 10; i++) {
                for (String p : List.of("/api/me", "/actuator/health", "/logout")) {
                    TestAuth.secure(ctx).get().uri(p).header("X-Test-Remote", ip).exchange();
                }
            }
            assertRedirectsToKeycloak(signIn(AUTH, ip, null));
        }

        @Test
        void bodyAndRetryAfter() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            write(fleet, "POST", null).expectStatus().isEqualTo(429)
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .expectHeader().valueEquals("Retry-After", "30")
                    .expectBody(String.class).isEqualTo(BODY);
        }

        @Test
        void retryAfterRoundsUp() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            CLOCK.now = T.plusMillis(29_500);
            write(fleet).expectStatus().isEqualTo(429).expectHeader().valueEquals("Retry-After", "1");
        }

        @Test
        void shellOriginCanReadThe429() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            write(fleet);
            write(fleet);
            write(fleet, "POST", SHELL).expectStatus().isEqualTo(429)
                    .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, SHELL);
            String ip = uniqueIp() + ":50000";
            signIn(AUTH, ip, null);
            signIn(AUTH, ip, null);
            TestAuth.secure(ctx).get().uri("http://localhost" + AUTH).header("X-Test-Remote", ip)
                    .header(HttpHeaders.ORIGIN, SHELL).exchange()
                    .expectStatus().isEqualTo(429)
                    .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, SHELL);
        }

        @Test
        void addressFromTheForwardingHeader() {
            // no connection address from the test filter: the first X-Forwarded-For value is the key
            signIn(AUTH, null, "10.0.0.1").expectStatus().is3xxRedirection();
            signIn(AUTH, null, "10.0.0.1").expectStatus().is3xxRedirection();
            signIn(AUTH, null, "10.0.0.1").expectStatus().isEqualTo(429);
            assertRedirectsToKeycloak(signIn(AUTH, null, "10.0.0.2"));
        }
    }

    /** Separate context: requests without an address share the single "unknown" bucket for the whole context. */
    @SpringBootTest(properties = {
            "erp.rate-limit.sign-in.capacity=2", "erp.rate-limit.sign-in.period=60s"})
    @AutoConfigureWebTestClient
    @DirtiesContext
    @Import({TestAuth.Repo.class, Config.class})
    static class NoAddress extends Base {
        @Test
        void requestWithoutAKnownAddress() {
            signIn(AUTH, null, null).expectStatus().is3xxRedirection();
            signIn(AUTH, null, null).expectStatus().is3xxRedirection();
            signIn(AUTH, null, null).expectStatus().isEqualTo(429);
        }
    }

    @SpringBootTest(properties = "erp.rate-limit.writes.capacity=5")
    @AutoConfigureWebTestClient
    @Import({TestAuth.Repo.class, Config.class})
    static class WritesOverride extends Base {
        @Test
        void override() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            for (int i = 0; i < 5; i++) {
                assertSent(write(fleet));
            }
            assertLimited(write(fleet));
            assertThat(SEEN).hasSize(5);
        }
    }

    @SpringBootTest
    @AutoConfigureWebTestClient
    @Import({TestAuth.Repo.class, Config.class})
    static class Defaults extends Base {
        @Test
        void defaults() {
            var fleet = session(uniqueSubject("fleet"), "fleet");
            for (int i = 0; i < 60; i++) {
                assertSent(write(fleet));
            }
            assertLimited(write(fleet));
            CLOCK.now = T.plus(Duration.ofSeconds(1)); // 60 per minute: one token a second
            assertSent(write(fleet));

            String ip = uniqueIp() + ":50000";
            for (int i = 0; i < 60; i++) {
                signIn(AUTH, ip, null).expectStatus().is3xxRedirection();
            }
            signIn(AUTH, ip, null).expectStatus().isEqualTo(429);
        }
    }
}
