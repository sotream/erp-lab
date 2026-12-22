package lab.erp.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicReference;
import lab.erp.gateway.TestDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Spec tenant-settings, "Tenant lookups are cached briefly". */
class TenantCacheTest {

    static final PostgreSQLContainer DB = new PostgreSQLContainer(TestDb.POSTGRES_IMAGE);

    static {
        DB.start();
    }

    final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
    JdbcClient jdbc;
    TenantRepository tenants;

    @BeforeEach
    void setUp() {
        jdbc = JdbcClient.create(new SingleConnectionDataSource(
                DB.getJdbcUrl(), DB.getUsername(), DB.getPassword(), true));
        jdbc.sql("drop table if exists tenant").update();
        jdbc.sql("create table tenant (id text primary key, name text, accent text, initials text, "
                + "updated_at timestamptz default now())").update();
        jdbc.sql("insert into tenant(id, name, accent, initials) values "
                + "('acme','Acme','terracotta','AL'), ('beta','Beta','terracotta','BF')").update();
        tenants = new TenantRepository(jdbc, TransactionOperations.withoutTransaction(), now::get, Duration.ofSeconds(30));
    }

    String name(String id) {
        return tenants.find(id).map(TenantRepository.Tenant::name).block();
    }

    void rename(String id, String name) {
        jdbc.sql("update tenant set name = ? where id = ?").params(name, id).update();
    }

    @Test
    void hitServesTheCachedRowUntilTheTtlEnds() {
        assertThat(name("acme")).isEqualTo("Acme");
        rename("acme", "Changed");
        now.set(now.get().plusSeconds(29));
        assertThat(name("acme")).isEqualTo("Acme");
        now.set(now.get().plusSeconds(1));
        assertThat(name("acme")).isEqualTo("Changed");
    }

    @Test
    void updateEvictsThatTenantOnly() {
        name("acme");
        name("beta");
        rename("beta", "Behind the cache");
        assertThat(tenants.update("acme", "Acme Cars", "ocean", "AC").block().name()).isEqualTo("Acme Cars");
        assertThat(name("acme")).isEqualTo("Acme Cars");
        assertThat(name("beta")).isEqualTo("Beta");
    }

    @Test
    void unknownTenantIsNotCached() {
        assertThat(name("gamma")).isNull();
        jdbc.sql("insert into tenant(id, name, accent, initials) values ('gamma','Gamma','plum','GC')").update();
        assertThat(name("gamma")).isEqualTo("Gamma");
    }
}
