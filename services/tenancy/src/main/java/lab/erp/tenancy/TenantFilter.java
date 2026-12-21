package lab.erp.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Sets the {@link TenantContext} of a request from the {@code tenant_id} claim of its access token. Place it right
 * after the bearer-token filter. A token with a missing or malformed claim gets 403 and never reaches a controller.
 * A request with no token is left alone: the authorization rules answer it (401 or permit-all like health).
 * The claim is the only source; a caller-sent {@code X-Tenant-Id} header is never read.
 */
public final class TenantFilter extends OncePerRequestFilter {

    public static final String CLAIM = "tenant_id";

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            chain.doFilter(req, res);
            return;
        }
        Object tenant = jwt.getClaim(CLAIM);
        if (!TenantContext.isValid(tenant)) {
            res.setStatus(HttpStatus.FORBIDDEN.value());
            res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            res.getOutputStream().write(
                    "{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try {
            TenantContext.call((String) tenant, () -> {
                chain.doFilter(req, res);
                return null;
            });
        } catch (ServletException | IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ServletException(e);
        }
    }
}
