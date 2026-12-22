package lab.erp.gateway.security;

import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
class MeController {

    record Me(String username, String name, List<String> roles, TenantRepository.Tenant tenant) {}

    private final TenantRepository tenants;

    MeController(TenantRepository tenants) {
        this.tenants = tenants;
    }

    /** TenantFilter has already refused a missing or unknown tenant_id, so the lookup always hits. */
    @GetMapping("/api/me")
    Mono<Me> me(@AuthenticationPrincipal OidcUser user) {
        var claims = user.getIdToken().getClaims();
        var id = String.valueOf(claims.get(TenantFilter.CLAIM));
        return tenants.find(id).map(t -> new Me(user.getPreferredUsername(), user.getFullName(), ErpRoles.of(claims), t));
    }
}
