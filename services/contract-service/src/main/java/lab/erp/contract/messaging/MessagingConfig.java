package lab.erp.contract.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import lab.erp.messaging.MessagingConfiguration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@Import(MessagingConfiguration.class)
public class MessagingConfig {

    public static final String COMMANDS = "fleet.vehicle-commands";
    public static final String EVENTS = "fleet.vehicle-events";

    public static final String BILLING_EVENTS = "billing.billing-events";
    public static final String CONTRACT_EVENTS = "contract.contract-events";

    @Bean
    NewTopic contractEvents() {
        return TopicBuilder.name(CONTRACT_EVENTS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic billingEvents() {
        return TopicBuilder.name(BILLING_EVENTS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic vehicleCommands() {
        return TopicBuilder.name(COMMANDS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic vehicleEvents() {
        return TopicBuilder.name(EVENTS).partitions(3).replicas(1).build();
    }
}
