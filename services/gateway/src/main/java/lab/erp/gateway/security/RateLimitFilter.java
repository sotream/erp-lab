package lab.erp.gateway.security;

import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Token bucket per key, in Redis so that all gateway instances share it (design D5, ADR 0029). Not a bean:
 * SecurityConfig adds two instances to the security chain.
 */
final class RateLimitFilter implements WebFilter {

    /** Takes one token atomically: 0 when allowed, otherwise whole seconds to wait (at least 1). */
    private static final RedisScript<Long> TAKE = RedisScript.of("""
            local s = redis.call('HMGET', KEYS[1], 'tokens', 'at')
            local capacity, period, now = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
            local tokens = capacity
            if s[1] then
              tokens = math.min(capacity, tonumber(s[1]) + math.max(0, now - tonumber(s[2])) * capacity / period)
            end
            local wait = 0
            if tokens >= 1 then
              tokens = tokens - 1
            else
              wait = math.max(1, math.ceil((1 - tokens) * period / capacity / 1000))
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'at', now)
            -- after one period the bucket is full again, the same as no bucket
            redis.call('PEXPIRE', KEYS[1], period)
            return wait
            """, Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final String prefix;
    private final Clock clock;
    private final int capacity;
    private final long periodMillis;
    private final Predicate<ServerWebExchange> counts;
    private final Function<ServerWebExchange, Mono<String>> key;

    RateLimitFilter(ReactiveStringRedisTemplate redis, String name, Clock clock, RateLimitProperties.Limit limit,
            Predicate<ServerWebExchange> counts, Function<ServerWebExchange, Mono<String>> key) {
        this.redis = redis;
        this.prefix = "ratelimit:" + name + ":";
        this.clock = clock;
        this.capacity = limit.capacity();
        this.periodMillis = limit.period().toMillis();
        this.counts = counts;
        this.key = key;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!counts.test(exchange)) {
            return chain.filter(exchange);
        }
        // no key (nobody signed in) passes; map + defaultIfEmpty because the Mono<Void> of a response is empty too
        return key.apply(exchange).flatMap(this::take).defaultIfEmpty(0L)
                .flatMap(wait -> wait == 0 ? chain.filter(exchange)
                        : SecurityConfig.problem(exchange, HttpStatus.TOO_MANY_REQUESTS, wait));
    }

    private Mono<Long> take(String k) {
        return redis.execute(TAKE, List.of(prefix + k),
                List.of(Integer.toString(capacity), Long.toString(periodMillis), Long.toString(clock.millis()))).next();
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
