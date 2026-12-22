package lab.erp.gateway.security;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionOperations;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * The tenant table (ADR 0027). Blocking JDBC, hopped onto boundedElastic. Row-level security shows a transaction only
 * the tenant it names, so every call names the tenant first: the signed token's claim.
 */
@Repository
class TenantRepository {

    record Tenant(String id, String name, String accent, String initials) {}

    private record Cached(Tenant tenant, Instant expires) {}

    private static final Set<String> PRESETS = Set.of("terracotta", "ocean", "forest", "plum", "slate");

    private final JdbcClient jdbc;
    private final TransactionOperations tx;
    private final InstantSource clock;
    private final Duration ttl;
    // Only found tenants, so the map holds at most one entry per row and a new tenant is accepted at once.
    // ponytail: eviction reaches this instance only; other gateway instances catch up after the TTL.
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final AtomicLong updates = new AtomicLong();

    TenantRepository(JdbcClient jdbc, TransactionOperations tx, InstantSource clock,
            @Value("${erp.gateway.tenant-cache-ttl:30s}") Duration ttl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.ttl = ttl;
    }

    Mono<Tenant> find(String id) {
        return Mono.defer(() -> {
            var hit = cache.get(id);
            if (hit != null && clock.instant().isBefore(hit.expires())) {
                return Mono.just(hit.tenant());
            }
            return Mono.fromCallable(() -> load(id)).subscribeOn(Schedulers.boundedElastic())
                    .flatMap(o -> Mono.justOrEmpty(o));
        });
    }

    private Optional<Tenant> load(String id) {
        long seen = updates.get();
        var expires = clock.instant().plus(ttl);
        var tenant = asTenant(id, () -> jdbc.sql("select id, name, accent, initials from tenant where id = ?")
                .param(id).query(Tenant.class).optional());
        tenant.ifPresent(t -> cache.put(id, new Cached(t, expires)));
        // an update that ran meanwhile may have left the old row in the cache: drop it
        if (updates.get() != seen) cache.remove(id);
        return tenant;
    }

    /** Only ever called with the caller's own tenant id. */
    Mono<Tenant> update(String id, String name, String accent, String initials) {
        return Mono.fromCallable(() -> {
            asTenant(id, () -> jdbc.sql(
                            "update tenant set name = ?, accent = ?, initials = ?, updated_at = now() where id = ?")
                    .params(name, accent, initials, id).update());
            updates.incrementAndGet();
            cache.remove(id);
            return Optional.<Void>empty();
        }).subscribeOn(Schedulers.boundedElastic()).then(find(id));
    }

    /** One transaction with {@code app.tenant_id} set; local to it, so it never stays on a pooled connection. */
    private <T> T asTenant(String id, Supplier<T> work) {
        return tx.execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', ?, true)").param(id).query(String.class).single();
            return work.get();
        });
    }

    /** A preset slug of tokens.css, or a custom colour (ADR 0028) as lower-case {@code #rrggbb}. */
    static boolean isAccent(String accent) {
        return PRESETS.contains(accent) || accent.matches("#[0-9a-f]{6}");
    }
}
