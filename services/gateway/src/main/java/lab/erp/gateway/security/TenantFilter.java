package lab.erp.gateway.security;

import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * ADR 0023: every signed-in /api call must carry a known tenant. Reads the {@code tenant_id} claim of the ID token,
 * answers 403 when it is missing, blank or unknown, and otherwise sets {@code X-Tenant-Id} for the services,
 * replacing whatever the client sent. Runs after authorization, so the caller is already authenticated.
 */
final class TenantFilter implements WebFilter {

    static final String HEADER = "X-Tenant-Id";
    static final String CLAIM = "tenant_id";

    private static final Logger LOG = LoggerFactory.getLogger(TenantFilter.class);

    private final TenantRepository tenants;

    TenantFilter(TenantRepository tenants) {
        this.tenants = tenants;
    }

    private Mono<TenantRepository.Tenant> resolve(Object claim) {
        return claim instanceof String id ? tenants.find(id) : Mono.empty();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!exchange.getRequest().getPath().value().startsWith("/api/")) {
            return chain.filter(exchange);
        }
        return exchange.getPrincipal().map(Optional::of).defaultIfEmpty(Optional.empty()).flatMap(p -> {
            if (!(p.orElse(null) instanceof OAuth2AuthenticationToken t) || !(t.getPrincipal() instanceof OidcUser u)) {
                return chain.filter(exchange);
            }
            return resolve(u.getIdToken().getClaims().get(CLAIM)).map(Optional::of).defaultIfEmpty(Optional.empty())
                    .flatMap(tenant -> {
                        if (tenant.isEmpty()) {
                            LOG.warn("tenant refused: claim {}",
                                    u.getIdToken().getClaims().containsKey(CLAIM) ? "unknown" : "missing");
                            return SecurityConfig.problem(exchange, HttpStatus.FORBIDDEN);
                        }
                        return chain.filter(exchange.mutate()
                                .request(r -> r.headers(h -> h.set(HEADER, tenant.get().id()))).build());
                    });
        });
    }
}
