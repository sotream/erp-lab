package lab.erp.gateway.security;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** The tenant table (ADR 0027). Blocking JDBC, hopped onto boundedElastic. */
@Repository
class TenantRepository {

    record Tenant(String id, String name, String accent, String initials) {}

    private final JdbcClient jdbc;

    TenantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ponytail: one primary-key read per /api call, no cache; add a short-TTL cache if the gateway DB gets hot.
    Mono<Tenant> find(String id) {
        return Mono.fromCallable(() -> jdbc.sql("select id, name, accent, initials from tenant where id = ?")
                        .param(id).query(Tenant.class).optional())
                .subscribeOn(Schedulers.boundedElastic()).flatMap(o -> Mono.justOrEmpty(o));
    }

    /** Only ever called with the caller's own tenant id. */
    Mono<Tenant> update(String id, String name, String accent, String initials) {
        return Mono.fromCallable(() -> {
            jdbc.sql("update tenant set name = ?, accent = ?, initials = ?, updated_at = now() where id = ?")
                    .params(name, accent, initials, id).update();
            return Optional.<Void>empty();
        }).subscribeOn(Schedulers.boundedElastic()).then(find(id));
    }

    static List<String> accents() {
        return List.of("terracotta", "ocean", "forest", "plum", "slate");
    }
}
