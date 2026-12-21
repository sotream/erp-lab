package lab.erp.contract;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String POSTGRES_IMAGE = "postgres:19";

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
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
