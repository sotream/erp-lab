package lab.erp.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class TenantFilterTest {

    final TenantFilter filter = new TenantFilter();
    final AtomicReference<Optional<String>> inside = new AtomicReference<>();
    final MockHttpServletRequest req = new MockHttpServletRequest();
    final MockHttpServletResponse res = new MockHttpServletResponse();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void signIn(Object tenantClaim) {
        var b = Jwt.withTokenValue("t").header("alg", "none").subject("u")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (tenantClaim != null) b.claim("tenant_id", tenantClaim);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(b.build(), List.of()));
    }

    MockFilterChain chain() {
        return new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest r, jakarta.servlet.ServletResponse s)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                inside.set(TenantContext.current());
                super.doFilter(r, s);
            }
        };
    }

    @Test
    void validClaimSetsTheContextForTheRequestOnly() throws Exception {
        signIn("beta");
        filter.doFilter(req, res, chain());
        assertThat(inside.get()).contains("beta");
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void missingOrMalformedClaimIs403AndTheChainIsNotCalled() throws Exception {
        for (Object bad : new Object[] {null, "", "ACME", "a b", 7, List.of("acme")}) {
            inside.set(null);
            var response = new MockHttpServletResponse();
            signIn(bad);
            filter.doFilter(new MockHttpServletRequest(), response, chain());
            assertThat(response.getStatus()).as("claim %s", bad).isEqualTo(403);
            assertThat(response.getContentType()).startsWith("application/problem+json");
            assertThat(inside.get()).isNull();
        }
    }

    @Test
    void requestWithoutATokenPassesWithNoTenant() throws Exception {
        filter.doFilter(req, res, chain());
        assertThat(inside.get()).isEmpty();
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void callerHeaderIsNotUsed() throws Exception {
        signIn("acme");
        req.addHeader("X-Tenant-Id", "beta");
        filter.doFilter(req, res, chain());
        assertThat(inside.get()).contains("acme");
    }
}
