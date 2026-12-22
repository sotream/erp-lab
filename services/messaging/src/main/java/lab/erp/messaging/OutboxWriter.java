package lab.erp.messaging;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lab.erp.tenancy.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a message to the outbox in the caller's transaction, so state and message commit together (ADR 0008).
 * The service's database needs the table {@code outbox(seq bigserial, event_id uuid, topic, message_key,
 * payload text, created_at timestamptz, sent_at timestamptz null, traceparent text null)}; {@link OutboxRelay}
 * reads the same columns. {@code traceparent} is the W3C trace context of the current span (null when there is none),
 * so the relay can continue the caller's trace after the delay. The payload carries {@code tenantId}, the tenant of the
 * caller's transaction; the column {@code tenant_id} (default: the transaction's tenant, with row-level security) holds
 * the same value. Appending with no tenant throws {@link IllegalStateException}.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;
    private final Tracer tracer;
    private final Propagator propagator;

    public OutboxWriter(JdbcTemplate jdbc, JsonMapper json, Clock clock, Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Payload is {@code eventId}, {@code type}, {@code occurredAt}, then {@code fields} in their iteration order.
     * Values must be a {@code String}, {@code Number} or {@code Boolean} (JSON text, number, boolean); any other type
     * throws {@link IllegalArgumentException} naming the field and the type, never the value, before anything is written. Amounts and personal data never go in events.
     * Null key, type, field names or values are rejected: leave an optional field out of the map.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, String key, String type, Map<String, ?> fields) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        String tenant = TenantContext.current().orElseThrow(() -> new IllegalStateException("no tenant for the event"));
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId.toString());
        payload.put("type", type);
        payload.put("occurredAt", now.toString());
        payload.put("tenantId", tenant);
        fields.forEach((name, value) -> {
            Objects.requireNonNull(name, "field name");
            Objects.requireNonNull(value, () -> "field value of " + name);
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean))
                throw new IllegalArgumentException("field value of " + name
                        + " must be a String, Number or Boolean, was " + value.getClass().getName());
            payload.put(name, value);
        });
        var span = tracer.currentSpan();
        var carrier = new HashMap<String, String>();
        if (span != null) propagator.inject(span.context(), carrier, Map::put);
        jdbc.update("""
                insert into outbox (event_id, topic, message_key, payload, created_at, traceparent)
                values (?, ?, ?, ?, ?, ?)""",
                eventId, topic, key, json.writeValueAsString(payload), Timestamp.from(now), carrier.get("traceparent"));
    }
}
