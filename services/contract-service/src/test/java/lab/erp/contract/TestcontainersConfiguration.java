package lab.erp.contract;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String POSTGRES_IMAGE = "postgres:19";

    /**
     * Two roles like in production (ADR 0024): Flyway connects as the schema owner, the service as the non-owner
     * {@code contract_app}. {@code erp.test.strict-rls=true} gives the app role no default tenant (see fixture-tenant.sql).
     */
    @Bean
    PostgreSQLContainer postgres(@Value("${erp.test.strict-rls:false}") boolean strict) {
        PostgreSQLContainer c = new PostgreSQLContainer(POSTGRES_IMAGE);
        return strict ? c.withInitScripts("tenancy/roles.sql")
                : c.withInitScripts("tenancy/roles.sql", "tenancy/fixture-tenant.sql");
    }

    @Bean
    DynamicPropertyRegistrar postgresRoles(PostgreSQLContainer postgres) {
        return registry -> {
            registry.add("spring.datasource.url", postgres::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "contract_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("spring.flyway.url", postgres::getJdbcUrl);
            registry.add("spring.flyway.user", () -> "contract_owner");
            registry.add("spring.flyway.password", () -> "owner");
            registry.add("erp.tenancy.sys.url", postgres::getJdbcUrl);
            registry.add("erp.tenancy.sys.username", () -> "contract_sys");
            registry.add("erp.tenancy.sys.password", () -> "sys");
        };
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer("apache/kafka:4.1.0");
    }

    /** Tests run against plaintext Testcontainers Kafka; the yml SASL settings are neutralised (design D6). */
    @Bean
    DynamicPropertyRegistrar plaintextKafka() {
        return registry -> {
            registry.add("spring.kafka.properties.security.protocol", () -> "PLAINTEXT");
            registry.add("spring.kafka.properties.sasl.jaas.config", () -> "");
        };
    }
}
