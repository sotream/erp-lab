package lab.erp.gateway.security;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * ADR 0027: list, read and update the caller's own tenant. Admin role only. The tenant is always the token's
 * {@code tenant_id}; any other id (existing or not) is 403, so the API cannot be used to probe other tenants.
 */
@RestController
class TenantAdminController {

    record Update(String name, String accent, String initials) {}

    private final TenantRepository tenants;

    TenantAdminController(TenantRepository tenants) {
        this.tenants = tenants;
    }

    private static String own(OidcUser user) {
        var claims = user.getIdToken().getClaims();
        if (!ErpRoles.of(claims).contains("admin") || !(claims.get(TenantFilter.CLAIM) instanceof String id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return id;
    }

    private static String own(OidcUser user, String requested) {
        var id = own(user);
        if (!id.equals(requested)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return id;
    }

    @GetMapping("/api/tenants")
    Mono<List<TenantRepository.Tenant>> list(@AuthenticationPrincipal OidcUser user) {
        return tenants.find(own(user)).map(List::of).defaultIfEmpty(List.of());
    }

    @GetMapping("/api/tenants/{id}")
    Mono<TenantRepository.Tenant> get(@AuthenticationPrincipal OidcUser user, @PathVariable String id) {
        return tenants.find(own(user, id));
    }

    @PutMapping("/api/tenants/{id}")
    Mono<TenantRepository.Tenant> update(
            @AuthenticationPrincipal OidcUser user, @PathVariable String id, @RequestBody Mono<Map<String, Object>> body) {
        var own = own(user, id);
        return body.defaultIfEmpty(Map.of()).flatMap(b -> {
            var name = b.get("name") instanceof String s ? s.strip() : "";
            var accent = b.get("accent") instanceof String s ? (s.startsWith("#") ? s.toLowerCase(Locale.ROOT) : s) : "";
            var initials = b.get("initials") instanceof String s ? s.toUpperCase(Locale.ROOT) : "";
            if (name.isEmpty() || name.length() > 60 || !TenantRepository.isAccent(accent)
                    || !initials.matches("[A-Z0-9]{1,3}")) {
                return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST));
            }
            return tenants.update(own, name, accent, initials);
        });
    }
}
