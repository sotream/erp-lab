package lab.erp.gateway;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** One Postgres for every gateway test context (the tenant table). Ryuk removes it when the JVM exits. */
@TestConfiguration(proxyBeanMethods = false)
class TestDb {

    static final String POSTGRES_IMAGE = "postgres:19";
    static final PostgreSQLContainer DB = new PostgreSQLContainer(POSTGRES_IMAGE);

    static {
        DB.start();
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return DB;
    }
}
