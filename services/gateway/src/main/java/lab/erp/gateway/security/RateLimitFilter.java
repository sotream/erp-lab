package lab.erp.gateway.security;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Token bucket per key, in memory (design D5). Not a bean: SecurityConfig adds two instances to the security chain.
 *
 * <p>ponytail: in-memory, per gateway instance; Redis or Bucket4j-JCache once there is more than one instance.
 */
final class RateLimitFilter implements WebFilter {

    private record State(double tokens, long last) {
    }

    private final Clock clock;
    private final int capacity;
    private final long periodMillis;
    private final Predicate<ServerWebExchange> counts;
    private final Function<ServerWebExchange, Mono<String>> key;
    // ponytail: memory is bounded only per period; spoofed sign-in keys between sweeps are uncapped. Add a size cap if that matters.
    private final ConcurrentHashMap<String, State> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastSweep;

    RateLimitFilter(Clock clock, RateLimitProperties.Limit limit, Predicate<ServerWebExchange> counts,
            Function<ServerWebExchange, Mono<String>> key) {
        this.clock = clock;
        this.capacity = limit.capacity();
        this.periodMillis = limit.period().toMillis();
        this.counts = counts;
        this.key = key;
        this.lastSweep = new AtomicLong(clock.millis());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!counts.test(exchange)) {
            return chain.filter(exchange);
        }
        // no key (nobody signed in) passes; map + defaultIfEmpty because the Mono<Void> of a response is empty too
        return key.apply(exchange).map(this::take).defaultIfEmpty(0L)
                .flatMap(wait -> wait == 0 ? chain.filter(exchange)
                        : SecurityConfig.problem(exchange, HttpStatus.TOO_MANY_REQUESTS, wait));
    }

    /** Takes one token: 0 when allowed, otherwise whole seconds to wait (at least 1). */
    private long take(String k) {
        long now = clock.millis();
        sweep(now);
        long[] wait = {0};
        buckets.compute(k, (x, s) -> {
            double tokens = s == null ? capacity
                    : Math.min(capacity, s.tokens + (double) Math.max(0, now - s.last) * capacity / periodMillis);
            if (tokens >= 1) {
                return new State(tokens - 1, now);
            }
            wait[0] = Math.max(1, (long) Math.ceil((1 - tokens) * periodMillis / capacity / 1000));
            return new State(tokens, now);
        });
        return wait[0];
    }

    /** At most once per period: the request that wins the compare-and-set drops buckets that are full again. */
    private void sweep(long now) {
        long last = lastSweep.get();
        if (now - last >= periodMillis && lastSweep.compareAndSet(last, now)) {
            buckets.entrySet().removeIf(e -> now - e.getValue().last >= periodMillis);
        }
    }

    static Predicate<ServerWebExchange> signInPaths() {
        return x -> {
            String p = x.getRequest().getPath().pathWithinApplication().value();
            return p.startsWith("/oauth2/authorization/") || p.startsWith("/login/oauth2/code/");
        };
    }

    static Predicate<ServerWebExchange> apiWrites() {
        return x -> {
            String m = x.getRequest().getMethod().name();
            return (m.equals("POST") || m.equals("PUT") || m.equals("PATCH") || m.equals("DELETE"))
                    && x.getRequest().getPath().pathWithinApplication().value().startsWith("/api/");
        };
    }

    /** Client address without the port; a request with no address shares the key "unknown". */
    static Mono<String> clientAddress(ServerWebExchange x) {
        InetSocketAddress a = x.getRequest().getRemoteAddress();
        return Mono.just(a == null ? "unknown"
                : a.isUnresolved() || a.getAddress() == null ? a.getHostString() : a.getAddress().getHostAddress());
    }

    /** The OIDC subject: stable per Keycloak user, unlike the user name. Empty when nobody is signed in. */
    static Mono<String> userSubject(ServerWebExchange x) {
        return ReactiveSecurityContextHolder.getContext().map(c -> c.getAuthentication())
                .map((Authentication a) -> a.getPrincipal() instanceof OidcUser u ? u.getSubject() : a.getName());
    }
}
