package lab.erp.gateway.security;

import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController {

    record Tenant(String id, String name) {}

    record Me(String username, String name, List<String> roles, Tenant tenant) {}

    private final TenancyProperties tenancy;

    MeController(TenancyProperties tenancy) {
        this.tenancy = tenancy;
    }

    /** TenantFilter has already refused a missing or unknown tenant_id, so the lookup always hits. */
    @GetMapping("/api/me")
    Me me(@AuthenticationPrincipal OidcUser user) {
        var claims = user.getIdToken().getClaims();
        var id = String.valueOf(claims.get(TenantFilter.CLAIM));
        return new Me(user.getPreferredUsername(), user.getFullName(), ErpRoles.of(claims),
                new Tenant(id, tenancy.tenants().get(id)));
    }
}
