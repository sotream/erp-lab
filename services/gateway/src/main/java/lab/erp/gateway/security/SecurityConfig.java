package lab.erp.gateway.security;

import static org.springframework.security.config.Customizer.withDefaults;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.oidc.authentication.ReactiveOidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.web.server.logout.OidcClientInitiatedServerLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.ReactiveOAuth2UserService;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.server.WebSessionServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoderFactory;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationFailureHandler;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.oauth2.client.web.DefaultReactiveOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.filter.reactive.ServerWebExchangeContextFilter;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

/**
 * BFF security (design D2/D3): the browser holds only the ERP_SESSION and XSRF-TOKEN cookies, tokens stay here.
 *
 * <p>Sessions are in Redis (Spring Session), so any gateway instance can serve any request (ADR 0029).
 * ponytail: ERP_SESSION is not Secure because local dev is HTTP; set server.reactive.session.cookie.secure
 * once the gateway is served over HTTPS.
 */
@Configuration
@EnableWebFluxSecurity
@EnableConfigurationProperties({RateLimitProperties.class})
class SecurityConfig {

    static final String REGISTRATION_ID = "keycloak";

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ReactiveClientRegistrationRepository clientRegistrations(
            @Value("${erp.keycloak.public-url}") String publicUrl,
            @Value("${erp.keycloak.internal-url}") String internalUrl,
            @Value("${erp.keycloak.realm}") String realm,
            @Value("${erp.keycloak.client-id}") String clientId,
            @Value("${erp.keycloak.client-secret}") String clientSecret) {
        String pub = publicUrl + "/realms/" + realm + "/protocol/openid-connect";
        String internal = internalUrl + "/realms/" + realm + "/protocol/openid-connect";
        return new InMemoryReactiveClientRegistrationRepository(ClientRegistration.withRegistrationId(REGISTRATION_ID)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope(OidcScopes.OPENID, OidcScopes.PROFILE)
                .authorizationUri(pub + "/auth")
                .tokenUri(internal + "/token")
                .jwkSetUri(internal + "/certs")
                .userNameAttributeName("preferred_username")
                .issuerUri(publicUrl + "/realms/" + realm)
                // Boot properties cannot set this; without it the logout handler skips Keycloak.
                .providerConfigurationMetadata(Map.of("end_session_endpoint", pub + "/logout"))
                .build());
    }

    /** ID tokens: signature from the internal JWKS, issuer must be the public URL. */
    @Bean
    ReactiveJwtDecoderFactory<ClientRegistration> idTokenDecoderFactory() {
        var factory = new ReactiveOidcIdTokenDecoderFactory();
        factory.setJwtValidatorFactory(reg -> new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(reg.getProviderDetails().getIssuerUri()),
                new OidcIdTokenValidator(reg)));
        return factory;
    }

    /** No user-info call: the ID token carries everything; authorities come from realm_access.roles. */
    @Bean
    ReactiveOAuth2UserService<OidcUserRequest, OidcUser> oidcUserService() {
        return request -> {
            var idToken = request.getIdToken();
            var authorities = ErpRoles.of(idToken.getClaims()).stream()
                    .map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList();
            return Mono.just(new DefaultOidcUser(authorities, idToken, "preferred_username"));
        };
    }

    @Bean
    ServerOAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new WebSessionServerOAuth2AuthorizedClientRepository();
    }

    @Bean
    ReactiveOAuth2AuthorizedClientManager authorizedClientManager(
            ReactiveClientRegistrationRepository registrations, ServerOAuth2AuthorizedClientRepository clients) {
        var delegate = new DefaultReactiveOAuth2AuthorizedClientManager(
                registrations, clients);
        delegate.setAuthorizedClientProvider(ReactiveOAuth2AuthorizedClientProviderBuilder.builder()
                .authorizationCode().refreshToken().build());
        // ponytail: only OAuth2AuthorizationException maps to 401; a Keycloak I/O failure on refresh stays 5xx.
        // A failed refresh means the Keycloak session ended: drop our session and answer 401, never 500.
        return request -> delegate.authorize(request).onErrorResume(
                OAuth2AuthorizationException.class,
                e -> Mono.deferContextual(ctx -> ServerWebExchangeContextFilter.getExchange(ctx)
                                .map(x -> x.getSession().flatMap(s -> s.invalidate())).orElse(Mono.empty())
                        .then(Mono.error(new ResponseStatusException(
                                HttpStatus.UNAUTHORIZED)))));
    }

    @Bean
    SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http, ReactiveClientRegistrationRepository registrations, Clock clock,
            RateLimitProperties limits, TenantRepository tenants, ReactiveStringRedisTemplate redis) {
        var csrfRepo = CookieServerCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepo.setCookieCustomizer(c -> c.sameSite("Lax"));
        var logoutHandler = new OidcClientInitiatedServerLogoutSuccessHandler(registrations);
        logoutHandler.setPostLogoutRedirectUri("{baseUrl}/");
        // Subscribe to the deferred token so the XSRF-TOKEN cookie is issued on every response.
        WebFilter csrfCookie = (exchange, chain) -> {
            Mono<CsrfToken> token = exchange.getAttribute(CsrfToken.class.getName());
            return (token == null ? Mono.<Void>empty() : token.then()).then(chain.filter(exchange));
        };
        var signInLimit = new RateLimitFilter(redis, "sign-in", clock, limits.signIn(), RateLimitFilter.signInPaths(),
                RateLimitFilter::clientAddress);
        var writeLimit = new RateLimitFilter(redis, "writes", clock, limits.writes(), RateLimitFilter.apiWrites(),
                RateLimitFilter::userSubject);
        return http
                .cors(withDefaults())
                .authorizeExchange(a -> a
                        .pathMatchers("/actuator/health", "/actuator/prometheus").permitAll()
                        .pathMatchers("/api/**").authenticated()
                        .anyExchange().permitAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((x, ex) -> problem(x, HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler((x, ex) -> problem(x, HttpStatus.FORBIDDEN)))
                .oauth2Login(o -> o
                        .authenticationSuccessHandler(new RedirectServerAuthenticationSuccessHandler("/?login=ok"))
                        .authenticationFailureHandler(
                                new RedirectServerAuthenticationFailureHandler("/?login=failed")))
                .csrf(c -> c.csrfTokenRepository(csrfRepo)
                        .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                        .accessDeniedHandler((x, ex) -> problem(x, HttpStatus.FORBIDDEN)))
                .addFilterAfter(csrfCookie, SecurityWebFiltersOrder.CSRF)
                .addFilterAfter(signInLimit, SecurityWebFiltersOrder.CORS)
                .addFilterAfter(writeLimit, SecurityWebFiltersOrder.AUTHORIZATION)
                .addFilterAfter(new TenantFilter(tenants), SecurityWebFiltersOrder.AUTHORIZATION)
                .logout(l -> l.logoutSuccessHandler(logoutHandler))
                .build();
    }

    static Mono<Void> problem(ServerWebExchange x, HttpStatus status) {
        return problem(x, status, 0);
    }

    static Mono<Void> problem(ServerWebExchange x, HttpStatus status, long retryAfterSeconds) {
        var res = x.getResponse();
        if (retryAfterSeconds > 0) {
            res.getHeaders().set("Retry-After", Long.toString(retryAfterSeconds));
        }
        res.setStatusCode(status);
        res.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] body = ("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + "}").getBytes(StandardCharsets.UTF_8);
        DataBuffer buf = res.bufferFactory().wrap(body);
        return res.writeWith(Mono.just(buf));
    }
}
