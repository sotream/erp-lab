package lab.erp.messaging;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent-consumer record (ADR 0008). The service's database needs the table
 * {@code processed_event(event_id uuid primary key, processed_at timestamptz)}.
 */
public class ProcessedEvents {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ProcessedEvents(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Joins the handler's transaction, so the record rolls back with the change. @return false for a duplicate */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId) {
        return jdbc.update(
                "insert into processed_event (event_id, processed_at) values (?, ?) on conflict do nothing",
                eventId, Timestamp.from(clock.instant())) == 1;
    }
}
