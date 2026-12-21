package lab.erp.gateway.security;

import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController {

    record Me(String username, String name, List<String> roles) {}

    @GetMapping("/api/me")
    Me me(@AuthenticationPrincipal OidcUser user) {
        var claims = user.getIdToken().getClaims();
        return new Me(user.getPreferredUsername(), user.getFullName(), ErpRoles.of(claims));
    }
}
