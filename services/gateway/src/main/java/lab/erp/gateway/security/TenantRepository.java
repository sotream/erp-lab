package lab.erp.gateway.security;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionOperations;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * The tenant table (ADR 0027). Blocking JDBC, hopped onto boundedElastic. Row-level security shows a transaction only
 * the tenant it names, so every call names the tenant first: the signed token's claim. Nothing is cached (ADR 0029):
 * a change is seen by every gateway instance on the next request.
 */
@Repository
class TenantRepository {

    record Tenant(String id, String name, String accent, String initials) {}

    private static final Set<String> PRESETS = Set.of("terracotta", "ocean", "forest", "plum", "slate");

    private final JdbcClient jdbc;
    private final TransactionOperations tx;

    TenantRepository(JdbcClient jdbc, TransactionOperations tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    Mono<Tenant> find(String id) {
        return Mono.fromCallable(() -> asTenant(id, () -> jdbc
                        .sql("select id, name, accent, initials from tenant where id = ?")
                        .param(id).query(Tenant.class).optional()))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(o -> Mono.justOrEmpty(o));
    }

    /** Only ever called with the caller's own tenant id. */
    Mono<Tenant> update(String id, String name, String accent, String initials) {
        return Mono.fromCallable(() -> asTenant(id, () -> jdbc.sql(
                                "update tenant set name = ?, accent = ?, initials = ?, updated_at = now() where id = ?")
                        .params(name, accent, initials, id).update()))
                .subscribeOn(Schedulers.boundedElastic()).then(find(id));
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
