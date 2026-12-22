package lab.erp.messaging;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import lab.erp.tenancy.SysJdbc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.support.ScheduledTaskObservationContext;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.json.JsonMapper;

/**
 * Opt in with {@code @Import(MessagingConfiguration.class)}. Needs a {@code JdbcTemplate}, {@code JsonMapper},
 * {@code KafkaTemplate<String, String>}, {@code Clock}, {@code Tracer}, {@code Propagator}, {@code MeterRegistry} and {@link SysJdbc} (the relay and the backlog gauge read all tenants' rows through it),
 * plus the {@code outbox} and {@code processed_event} tables described on {@link OutboxWriter} and {@link ProcessedEvents}.
 */
@Configuration
@EnableScheduling
public class MessagingConfiguration {

    @Bean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, JsonMapper json, Clock clock, Tracer tracer, Propagator propagator) {
        return new OutboxWriter(jdbc, json, clock, tracer, propagator);
    }

    @Bean
    OutboxRelay outboxRelay(SysJdbc sys, KafkaTemplate<String, String> kafka, Clock clock, Tracer tracer,
            Propagator propagator) {
        return new OutboxRelay(sys.template(), kafka, clock, tracer, propagator);
    }

    /** One trace per relay tick (every 500 ms) would drown the real ones; other scheduled jobs keep theirs. */
    @Bean
    ObservationPredicate skipRelayTicks() {
        return (name, context) -> !(context instanceof ScheduledTaskObservationContext s
                && s.getTargetClass() == OutboxRelay.class);
    }

    /** Backlog size, read at scrape time; NaN when the query fails. */
    @Bean
    Gauge outboxUnsent(MeterRegistry registry, SysJdbc sys) {
        return Gauge.builder("erp.outbox.unsent", () -> {
            try {
                return sys.template().queryForObject("select count(*) from outbox where sent_at is null", Double.class);
            } catch (RuntimeException e) {
                return Double.NaN;
            }
        }).strongReference(true).register(registry);
    }

    @Bean
    ProcessedEvents processedEvents(JdbcTemplate jdbc, Clock clock) {
        return new ProcessedEvents(jdbc, clock);
    }

    /** Transient failures (optimistic lock, DB down) retry forever; malformed records never get here. */
    @Bean
    DefaultErrorHandler errorHandler() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.setLogLevel(KafkaException.Level.WARN); // keeps record contents out of Spring Kafka's own logs
        return handler;
    }
}
