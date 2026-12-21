package lab.erp.gateway;

import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.springframework.web.util.UriComponentsBuilder;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** user-sessions scenarios that need no real Keycloak. Bound to the context (mock), not a socket. */
@SpringBootTest
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
class UserSessionsTest {

    static final HttpServer FLEET = start();
    static final AtomicReference<String> seen = new AtomicReference<>();

    static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                seen.set(ex.getRequestMethod() + " " + ex.getRequestURI() + " " + body);
                byte[] out = "{\"id\":\"1\"}".getBytes(StandardCharsets.UTF_8);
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

    /** Stand-in for Keycloak's backchannel (token and JWKS) on the internal URL. */
    static final RSAKey KC_KEY = keyPair();
    static final AtomicReference<String> kcIdToken = new AtomicReference<>();
    static final HttpServer KEYCLOAK = startKeycloak();

    static RSAKey keyPair() {
        try {
            return new RSAKeyGenerator(2048).keyID("k1").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static HttpServer startKeycloak() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/auth/realms/erp-lab/protocol/openid-connect/certs", ex -> {
                reply(ex, new JWKSet(KC_KEY.toPublicJWK()).toString());
            });
            s.createContext("/auth/realms/erp-lab/protocol/openid-connect/token", ex -> {
                ex.getRequestBody().readAllBytes();
                reply(ex, "{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"expires_in\":300,"
                        + "\"refresh_token\":\"rt\",\"id_token\":\"" + kcIdToken.get() + "\"}");
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void reply(com.sun.net.httpserver.HttpExchange ex, String json) throws IOException {
        byte[] out = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("FLEET_SERVICE_URL", () -> "http://localhost:" + FLEET.getAddress().getPort());
        r.add("erp.keycloak.internal-url", () -> "http://localhost:" + KEYCLOAK.getAddress().getPort() + "/auth");
    }

    @AfterAll
    static void stop() {
        FLEET.stop(0);
        KEYCLOAK.stop(0);
    }

    @org.springframework.beans.factory.annotation.Value("${erp.keycloak.public-url}")
    String publicUrl;

    static String decode(String v) {
        return java.net.URLDecoder.decode(v, StandardCharsets.UTF_8);
    }

    record Started(String state, String nonce, String session) {}

    /** Starts the authorization flow; the gateway keeps state and nonce in the ERP_SESSION session. */
    Started startLogin() {
        var res = anonymous().get().uri("http://localhost:3000/oauth2/authorization/keycloak").exchange()
                .expectStatus().is3xxRedirection().returnResult(String.class);
        var query = UriComponentsBuilder.fromUriString(res.getResponseHeaders().getFirst(HttpHeaders.LOCATION))
                .build().getQueryParams();
        var session = res.getResponseCookies().getFirst("ERP_SESSION");
        assertThat(session).as("ERP_SESSION after starting login").isNotNull();
        return new Started(decode(query.getFirst("state")), decode(query.getFirst("nonce")), session.getValue());
    }

    @Autowired
    org.springframework.context.ApplicationContext ctx;

    @Autowired
    WebTestClient client;

    WebTestClient anonymous() {
        return TestAuth.secure(ctx);
    }

    WebTestClient signedIn() {
        return TestAuth.secure(ctx).mutateWith(TestAuth.fleetUser(ctx));
    }

    @BeforeEach
    void reset() {
        seen.set(null);
        TestAuth.CLIENTS.clear();
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token",
                java.time.Instant.now().plusSeconds(300)));
    }

    /** Issues the XSRF-TOKEN cookie with a harmless GET and returns its value. */
    String csrfToken() {
        String token = signedIn().get().uri("/api/me").exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseCookies().getFirst("XSRF-TOKEN").getValue();
        assertThat(token).isNotBlank();
        return token;
    }

    @Test
    void signedIn_meReturnsUserAndOnlyErpLabRoles() {
        signedIn().get().uri("/api/me").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("fleet")
                .jsonPath("$.name").isEqualTo("Fleet Manager")
                .jsonPath("$.roles.length()").isEqualTo(1)
                .jsonPath("$.roles[0]").isEqualTo("fleet-manager")
                .jsonPath("$.tenant.id").isEqualTo("acme")
                .jsonPath("$.tenant.name").isEqualTo("Acme Leasing");
    }

    @Test
    void signedOut_meIs401() {
        anonymous().get().uri("/api/me").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void noSession_apiCallGets401ProblemJsonWithoutRedirect() {
        anonymous().get().uri("/api/fleet/vehicles").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().doesNotExist(HttpHeaders.LOCATION);
        assertThat(seen.get()).isNull();
    }

    @Test
    void missingCsrfHeader_postGets403ProblemJsonAndReachesNoService() {
        signedIn().post().uri("/api/fleet/vehicles")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(seen.get()).isNull();
    }

    @Test
    void validCsrfHeader_postReachesTheFleetService() {
        String token = csrfToken();
        signedIn().post().uri("/api/fleet/vehicles")
                .cookie("XSRF-TOKEN", token).header("X-XSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange()
                .expectStatus().isOk();
        assertThat(seen.get()).startsWith("POST /api/fleet/vehicles");
    }

    @Test
    void logout_redirectsToKeycloakWithIdTokenHintAndPostLogoutRedirect() {
        String token = csrfToken();
        var res = signedIn().post().uri("/logout")
                .cookie("XSRF-TOKEN", token).header("X-XSRF-TOKEN", token)
                .exchange()
                .expectStatus().is3xxRedirection()
                .returnResult(String.class);
        String location = res.getResponseHeaders().getFirst(HttpHeaders.LOCATION);
        assertThat(location).contains("/protocol/openid-connect/logout")
                .contains("id_token_hint=")
                .contains("post_logout_redirect_uri=");
    }

    @Test
    void unknownStateOnTheCallback_redirectsToLoginFailedWithoutSession() {
        var res = anonymous().get().uri("http://localhost:3000/login/oauth2/code/keycloak?code=x&state=unknown").exchange()
                .expectStatus().is3xxRedirection()
                .returnResult(String.class);
        assertThat(res.getResponseHeaders().getFirst(HttpHeaders.LOCATION)).isEqualTo("/?login=failed");
        assertThat(res.getResponseCookies().getFirst("ERP_SESSION")).isNull();
    }

    @Test
    void keycloakDeniesAccess_redirectsToLoginFailedWithoutSession() {
        var started = startLogin();
        var res = anonymous().get()
                .uri("http://localhost:3000/login/oauth2/code/keycloak?error=access_denied&state=" + started.state())
                .cookie("ERP_SESSION", started.session()).exchange()
                .expectStatus().is3xxRedirection()
                .returnResult(String.class);
        assertThat(res.getResponseHeaders().getFirst(HttpHeaders.LOCATION)).isEqualTo("/?login=failed");
        assertThat(res.getResponseCookies().getFirst("ERP_SESSION")).isNull();
    }

    @Test
    void successCarriesTheMarker() throws Exception {
        var started = startLogin();
        var now = new Date();
        var claims = new JWTClaimsSet.Builder()
                .issuer(publicUrl + "/realms/erp-lab").subject("u-1").audience("erp-gateway")
                .claim("nonce", started.nonce()).claim("preferred_username", "fleet")
                .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of("fleet-manager")))
                .issueTime(now).expirationTime(new Date(now.getTime() + 300_000)).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), claims);
        jwt.sign(new RSASSASigner(KC_KEY));
        kcIdToken.set(jwt.serialize());

        var res = anonymous().get()
                .uri("http://localhost:3000/login/oauth2/code/keycloak?code=c&state=" + started.state())
                .cookie("ERP_SESSION", started.session()).exchange()
                .expectStatus().is3xxRedirection()
                .returnResult(String.class);
        assertThat(res.getResponseHeaders().getFirst(HttpHeaders.LOCATION)).isEqualTo("/?login=ok");
        assertThat(res.getResponseCookies().getFirst("ERP_SESSION")).isNotNull();
    }
}
