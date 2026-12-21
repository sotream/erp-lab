package lab.erp.fleet.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/** JWT resource server: authorization by method and path so 401 and 403 come before body validation (400). */
@Configuration
class SecurityConfig {

    private static final String[] ROLES = {"sales", "credit-officer", "fleet-manager", "accountant", "admin"};

    private static final AuthorizationManager<RequestAuthorizationContext> RECORDER = (auth, ctx) -> {
        Authentication a = auth.get();
        boolean role = a.getAuthorities().stream()
                .anyMatch(g -> g.getAuthority().equals("ROLE_fleet-manager") || g.getAuthority().equals("ROLE_admin"));
        boolean named = a.getPrincipal() instanceof Jwt jwt && jwt.getClaimAsString("preferred_username") != null
                && !jwt.getClaimAsString("preferred_username").isBlank()
                && jwt.getClaimAsString("preferred_username").length() <= 255;
        return new AuthorizationDecision(role && named);
    };

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JsonMapper json) {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus").permitAll()
                        // damage text may hold personal data: sales and credit-officer only see returnId on a vehicle
                        .requestMatchers(HttpMethod.GET, "/api/fleet/returns/*")
                        .hasAnyRole("fleet-manager", "admin", "accountant", "billing-service")
                        .requestMatchers(HttpMethod.GET, "/api/fleet/swaps/*")
                        .hasAnyRole("fleet-manager", "admin", "accountant", "billing-service")
                        .requestMatchers(HttpMethod.GET, "/api/fleet/**").hasAnyRole(ROLES)
                        // the token must name its user (recordedBy); checked here so 403 comes before body validation
                        .requestMatchers(HttpMethod.POST, "/api/fleet/vehicles/*/return", "/api/fleet/vehicles/*/swap").access(RECORDER)
                        .requestMatchers(HttpMethod.POST, "/api/fleet/**")
                        .hasAnyRole("fleet-manager", "admin")
                        .anyRequest().denyAll())
                // after the bearer filter: the token's tenant_id becomes the request's tenant, or 403
                .addFilterAfter(new lab.erp.tenancy.TenantFilter("billing-service"),
                        org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(converter()))
                        .authenticationEntryPoint((req, res, e) -> {
                            res.setHeader("WWW-Authenticate", "Bearer");
                            problem(json, req, res, HttpStatus.UNAUTHORIZED);
                        }))
                .exceptionHandling(e -> e
                        .accessDeniedHandler((req, res, ex) -> problem(json, req, res, HttpStatus.FORBIDDEN)))
                .build();
    }

    private static JwtAuthenticationConverter converter() {
        JwtAuthenticationConverter c = new JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(SecurityConfig::realmRoles);
        return c;
    }

    private static Collection<GrantedAuthority> realmRoles(Jwt jwt) {
        Object access = jwt.getClaim("realm_access");
        if (access instanceof Map<?, ?> m && m.get("roles") instanceof List<?> roles) {
            return roles.stream()
                    .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                    .toList();
        }
        return List.of();
    }

    private static void problem(JsonMapper json, HttpServletRequest req, HttpServletResponse res, HttpStatus status)
            throws java.io.IOException {
        ProblemDetail p = ProblemDetail.forStatus(status);
        p.setTitle(status.getReasonPhrase());
        p.setInstance(java.net.URI.create(req.getRequestURI()));
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.getWriter().write(json.writeValueAsString(p));
    }
}
