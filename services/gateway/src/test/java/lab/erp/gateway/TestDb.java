package lab.erp.gateway;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One Postgres (the tenant table) and one Redis (sessions, rate limits) for every gateway test context. Ryuk removes it when the JVM exits. The roles are
 * the real ones (ADR 0027): {@code gateway} owns and migrates, {@code gateway_app} serves and is bound by row-level
 * security. {@link #admin()} is the superuser, for fixtures and assertions.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestDb {

    public static final String POSTGRES_IMAGE = "postgres:19";
    static final PostgreSQLContainer DB = new PostgreSQLContainer(POSTGRES_IMAGE);

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4-alpine").withExposedPorts(6379);
    /** A Redis database per test context: rate-limit buckets of one context never count in another. */
    private static final AtomicInteger CONTEXTS = new AtomicInteger();

    static {
        REDIS.start();
        DB.start();
        for (String sql : new String[] {
                "create role gateway login password 'owner'",
                "create role gateway_app login password 'app'",
                "grant create, usage on schema public to gateway",
                "grant usage on schema public to gateway_app"}) {
            admin().execute(sql);
        }
    }

    static JdbcTemplate admin() {
        return new JdbcTemplate(new DriverManagerDataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword()));
    }

    static JdbcTemplate as(String user, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(DB.getJdbcUrl(), user, password));
    }

    @Bean
    DynamicPropertyRegistrar database() {
        return registry -> {
            int redisDb = CONTEXTS.getAndIncrement() % 16;
            registry.add("spring.data.redis.host", REDIS::getHost);
            registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
            registry.add("spring.data.redis.database", () -> redisDb);
            registry.add("spring.datasource.url", DB::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "gateway_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("spring.flyway.user", () -> "gateway");
            registry.add("spring.flyway.password", () -> "owner");
        };
    }
}
