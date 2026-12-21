package lab.erp.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls unsent outbox rows and publishes them (at-least-once, ADR 0008).
 * ponytail: sent rows are never pruned (add a cleanup job when the table grows); one relay instance per service
 * (several would need a leader or partitioned claims).
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final Clock clock;
    private final Tracer tracer;
    private final Propagator propagator;
    private final TransactionTemplate tx;

    /** @param jdbc the system login's template (ADR 0025): the relay serves every tenant and owns its transaction */
    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, Clock clock, Tracer tracer,
            Propagator propagator) {
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        this.tx.setTimeout(30);
        this.tracer = tracer;
        this.propagator = propagator;
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.clock = clock;
    }

    /**
     * Sends rows in seq order and marks only the confirmed prefix as sent. A failed row may be resent after a
     * later one was already delivered; that is safe because rows for one key are causally ordered (ADR 0008).
     * The transaction is bounded by the producer timeouts.
     */
    @Scheduled(fixedDelay = 500)
    void relay() {
        tx.executeWithoutResult(s -> relayBatch());
    }

    private void relayBatch() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select seq, topic, message_key, payload, traceparent from outbox where sent_at is null
                order by seq limit 100 for update skip locked""");
        // send() can throw synchronously (e.g. record too large): stop there, the sent prefix is still confirmed below
        var sends = new ArrayList<CompletableFuture<?>>();
        for (var r : rows) {
            // one "outbox send" span per row: child of the stored context, or a new trace when the row has none
            String traceparent = (String) r.get("traceparent");
            Span span = null;
            try {
                span = (traceparent == null ? tracer.spanBuilder().setNoParent()
                        : propagator.extract(Map.of("traceparent", traceparent), Map::get)).name("outbox send").start();
                try (var ignored = tracer.withSpan(span)) {
                    sends.add(kafka.send((String) r.get("topic"), (String) r.get("message_key"),
                            (String) r.get("payload")));
                }
            } catch (RuntimeException e) {
                if (span != null) span.error(e);
                log.warn("Outbox send failed at seq {}; retrying next tick", r.get("seq"), e);
                break;
            } finally {
                if (span != null) span.end();
            }
        }
        Timestamp now = Timestamp.from(clock.instant());
        for (int i = 0; i < sends.size(); i++) {
            try {
                sends.get(i).orTimeout(10, TimeUnit.SECONDS).join();
            } catch (RuntimeException e) {
                log.warn("Outbox send failed at seq {}; retrying next tick", rows.get(i).get("seq"));
                return;
            }
            jdbc.update("update outbox set sent_at = ? where seq = ?", now, rows.get(i).get("seq"));
        }
    }
}
