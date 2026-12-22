package lab.erp.gateway;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Shared helpers: a signed-in user and an in-memory authorized-client repository the tests can seed. */
final class TestAuth {

    /** Clients by registration id; the test repository ignores the principal. */
    static final Map<String, OAuth2AuthorizedClient> CLIENTS = new ConcurrentHashMap<>();

    static ClientRegistration appRegistration(org.springframework.context.ApplicationContext ctx) {
        return ctx.getBean(org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository.class)
                .findByRegistrationId("keycloak").block();
    }

    static SecurityMockServerConfigurers.OidcLoginMutator fleetUser(org.springframework.context.ApplicationContext ctx) {
        return SecurityMockServerConfigurers.mockOidcLogin().clientRegistration(appRegistration(ctx))
                .idToken(t -> t.claim("preferred_username", "fleet")
                        .claim("name", "Fleet Manager")
                        .claim("tenant_id", "acme").claim("realm_access", Map.of("roles", List.of(
                                "fleet-manager", "offline_access", "uma_authorization", "default-roles-erp-lab"))))
                .userInfoToken(u -> u.claim("preferred_username", "fleet"))
                .authorities(new SimpleGrantedAuthority("ROLE_fleet-manager"),
                        new SimpleGrantedAuthority("ROLE_offline_access"),
                        new SimpleGrantedAuthority("ROLE_uma_authorization"),
                        new SimpleGrantedAuthority("ROLE_default-roles-erp-lab"));
    }

    static org.springframework.test.web.reactive.server.WebTestClient secure(
            org.springframework.context.ApplicationContext ctx) {
        return org.springframework.test.web.reactive.server.WebTestClient.bindToApplicationContext(ctx)
                .apply(SecurityMockServerConfigurers.springSecurity()).configureClient().build();
    }

    static ClientRegistration registration(String tokenUri) {
        return ClientRegistration.withRegistrationId("keycloak")
                .clientId("erp-gateway").clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("http://localhost/auth").tokenUri(tokenUri)
                .build();
    }

    static OAuth2AuthorizedClient client(ClientRegistration reg, String access, Instant expiresAt) {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, access,
                expiresAt.minusSeconds(300), expiresAt);
        return new OAuth2AuthorizedClient(reg, "fleet", token,
                new OAuth2RefreshToken("refresh-1", expiresAt.minusSeconds(300)));
    }

    @TestConfiguration
    @org.springframework.context.annotation.Import(TestDb.class)
    static class Repo {
        @Bean
        @Primary
        ServerOAuth2AuthorizedClientRepository testAuthorizedClients() {
            return new ServerOAuth2AuthorizedClientRepository() {
                @Override
                @SuppressWarnings("unchecked")
                public <T extends OAuth2AuthorizedClient> Mono<T> loadAuthorizedClient(
                        String id, Authentication principal, ServerWebExchange exchange) {
                    return Mono.justOrEmpty((T) CLIENTS.get(id));
                }

                @Override
                public Mono<Void> saveAuthorizedClient(
                        OAuth2AuthorizedClient c, Authentication principal, ServerWebExchange exchange) {
                    return Mono.fromRunnable(() -> CLIENTS.put(c.getClientRegistration().getRegistrationId(), c));
                }

                @Override
                public Mono<Void> removeAuthorizedClient(
                        String id, Authentication principal, ServerWebExchange exchange) {
                    return Mono.fromRunnable(() -> CLIENTS.remove(id));
                }
            };
        }
    }

    private TestAuth() {}
}
