package lab.erp.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Spec tenant-settings: tenants in a table, the admin API is admin-only and always scoped to the caller's tenant. */
@SpringBootTest(properties = "erp.gateway.tenant-cache-ttl=0s") // rows are edited behind the gateway here
@AutoConfigureWebTestClient
@Import(TestAuth.Repo.class)
class TenantAdminTest {

    @Autowired
    ApplicationContext ctx;

    final JdbcTemplate jdbc = TestDb.admin();

    @BeforeEach
    void reset() {
        TestAuth.CLIENTS.put("keycloak", TestAuth.client(
                TestAuth.appRegistration(ctx), "user-token", Instant.now().plusSeconds(300)));
        jdbc.update("update tenant set name='Acme Leasing', accent='terracotta', initials='AL' where id='acme'");
        jdbc.update("update tenant set name='Beta Fleet', accent='terracotta', initials='BF' where id='beta'");
        jdbc.update("delete from tenant where id='gamma'");
    }

    WebTestClient as(String tenant, String role) {
        return TestAuth.secure(ctx).mutateWith(SecurityMockServerConfigurers.csrf()).mutateWith(SecurityMockServerConfigurers.mockOidcLogin()
                .clientRegistration(TestAuth.appRegistration(ctx))
                .idToken(t -> t.claim("preferred_username", "u").claim("name", "U").claim("tenant_id", tenant)
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    String row(String id) {
        return jdbc.queryForObject("select name || '|' || accent || '|' || initials from tenant where id=?",
                String.class, id);
    }

    static Map<String, String> body(String name, String accent, String initials) {
        return Map.of("name", name, "accent", accent, "initials", initials);
    }

    @Test
    void seedTenantsAreInTheTable() {
        assertThat(row("acme")).isEqualTo("Acme Leasing|terracotta|AL");
        assertThat(row("beta")).isEqualTo("Beta Fleet|terracotta|BF");
    }

    @Test
    void tenantAddedToTheTableIsAcceptedWithoutRestart() {
        jdbc.update("insert into tenant(id,name,accent,initials) values ('gamma','Gamma Cars','plum','GC')");
        as("gamma", "sales").get().uri("/api/me").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.tenant.name").isEqualTo("Gamma Cars")
                .jsonPath("$.tenant.accent").isEqualTo("plum")
                .jsonPath("$.tenant.initials").isEqualTo("GC");
    }

    @Test
    void tenantMissingFromTheTableIs403() {
        as("ghost", "admin").get().uri("/api/me").exchange().expectStatus().isForbidden();
    }

    @Test
    void meCarriesTheBranding() {
        as("acme", "sales").get().uri("/api/me").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.tenant.id").isEqualTo("acme")
                .jsonPath("$.tenant.accent").isEqualTo("terracotta")
                .jsonPath("$.tenant.initials").isEqualTo("AL");
    }

    @Test
    void adminListsOnlyTheirTenant() {
        as("acme", "admin").get().uri("/api/tenants").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.length()").isEqualTo(1)
                .jsonPath("$[0].id").isEqualTo("acme")
                .jsonPath("$[0].name").isEqualTo("Acme Leasing");
    }

    @Test
    void adminReadsTheirTenant() {
        as("acme", "admin").get().uri("/api/tenants/acme").exchange().expectStatus().isOk().expectBody()
                .jsonPath("$.id").isEqualTo("acme").jsonPath("$.accent").isEqualTo("terracotta")
                .jsonPath("$.initials").isEqualTo("AL");
    }

    @Test
    void adminUpdatesTheirTenant() {
        as("acme", "admin").put().uri("/api/tenants/acme").bodyValue(body("Acme Cars", "ocean", "ac")).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.initials").isEqualTo("AC");
        assertThat(row("acme")).isEqualTo("Acme Cars|ocean|AC");
        as("acme", "sales").get().uri("/api/me").exchange().expectBody()
                .jsonPath("$.tenant.name").isEqualTo("Acme Cars").jsonPath("$.tenant.accent").isEqualTo("ocean");
    }

    @Test
    void nameIsTrimmedAndInitialsUpperCased() {
        as("acme", "admin").put().uri("/api/tenants/acme").bodyValue(body("  Acme Cars  ", "forest", "ab1"))
                .exchange().expectStatus().isOk();
        assertThat(row("acme")).isEqualTo("Acme Cars|forest|AB1");
    }

    @Test
    void customColourIsStoredInLowerCase() {
        as("acme", "admin").put().uri("/api/tenants/acme").bodyValue(body("Acme", "#1A2B3C", "AC")).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.accent").isEqualTo("#1a2b3c");
        assertThat(row("acme")).isEqualTo("Acme|#1a2b3c|AC");
    }

    @Test
    void anotherTenantIsNeverReachable() {
        var admin = as("acme", "admin");
        admin.get().uri("/api/tenants/beta").exchange().expectStatus().isForbidden();
        admin.put().uri("/api/tenants/beta").bodyValue(body("Hacked", "ocean", "HX")).exchange()
                .expectStatus().isForbidden();
        assertThat(row("beta")).isEqualTo("Beta Fleet|terracotta|BF");
    }

    @Test
    void unknownIdIs403LikeAForeignOne() {
        as("acme", "admin").get().uri("/api/tenants/ghost").exchange().expectStatus().isForbidden();
        as("acme", "admin").put().uri("/api/tenants/ghost").bodyValue(body("X", "ocean", "X")).exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void otherTenantsAdminSeesOnlyTheirs() {
        as("beta", "admin").get().uri("/api/tenants").exchange().expectBody()
                .jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].id").isEqualTo("beta");
    }

    @Test
    void nonAdminRolesAreRefusedProblemJson() {
        for (String role : List.of("fleet-manager", "sales", "accountant", "credit-officer")) {
            var c = as("acme", role);
            c.get().uri("/api/tenants").exchange().expectStatus().isForbidden()
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            c.get().uri("/api/tenants/acme").exchange().expectStatus().isForbidden();
            c.put().uri("/api/tenants/acme").bodyValue(body("Mine", "ocean", "MI")).exchange()
                    .expectStatus().isForbidden();
        }
        assertThat(row("acme")).isEqualTo("Acme Leasing|terracotta|AL");
    }

    @Test
    void anonymousIs401() {
        TestAuth.secure(ctx).get().uri("/api/tenants").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void invalidInputIs400AndChangesNothing() {
        var admin = as("acme", "admin");
        List<Map<String, String>> bad = List.of(
                body("   ", "ocean", "AC"),
                body("x".repeat(61), "ocean", "AC"),
                body("Acme", "neon", "AC"),
                body("Acme", "#12345", "AC"),
                body("Acme", "#1234567", "AC"),
                body("Acme", "#ggg000", "AC"),
                body("Acme", "#123456;x:y", "AC"),
                body("Acme", "ocean", ""),
                body("Acme", "ocean", "ABCD"),
                body("Acme", "ocean", "A-"),
                Map.of("name", "Acme", "accent", "ocean"),
                Map.of());
        for (var b : bad) {
            admin.put().uri("/api/tenants/acme").bodyValue(b).exchange().expectStatus().isBadRequest()
                    .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        }
        assertThat(row("acme")).isEqualTo("Acme Leasing|terracotta|AL");
    }
}
