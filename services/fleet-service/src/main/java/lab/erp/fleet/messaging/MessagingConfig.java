package lab.erp.fleet.messaging;

import lab.erp.messaging.MessagingConfiguration;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.context.annotation.Import;

@Configuration
@Import(MessagingConfiguration.class)
class MessagingConfig {

    static final String COMMANDS = "fleet.vehicle-commands";
    static final String EVENTS = "fleet.vehicle-events";

    @Bean
    NewTopic vehicleCommands() {
        return TopicBuilder.name(COMMANDS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic vehicleEvents() {
        return TopicBuilder.name(EVENTS).partitions(3).replicas(1).build();
    }
}
