package lab.erp.billing.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@Import(lab.erp.messaging.MessagingConfiguration.class)
public class MessagingConfig {

    public static final String CONTRACT_EVENTS = "contract.contract-events";
    public static final String BILLING_EVENTS = "billing.billing-events";

    @Bean
    NewTopic contractEvents() {
        return TopicBuilder.name(CONTRACT_EVENTS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic billingEvents() {
        return TopicBuilder.name(BILLING_EVENTS).partitions(3).replicas(1).build();
    }
}
