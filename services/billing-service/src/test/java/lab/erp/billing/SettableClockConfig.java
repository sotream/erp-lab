package lab.erp.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Test clock a test can move forward: {@code SettableClockConfig.CLOCK.advance(Duration.ofMinutes(1))}. */
@TestConfiguration(proxyBeanMethods = false)
public class SettableClockConfig {

    public static final SettableClock CLOCK = new SettableClock();

    public static final class SettableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-15T09:00:00Z");
        private final ZoneId zone;

        SettableClock() { this(ZoneId.of("UTC")); }

        private SettableClock(ZoneId zone) { this.zone = zone; }

        public synchronized void advance(Duration d) { now = now.plus(d); }

        @Override public ZoneId getZone() { return zone; }

        @Override public Clock withZone(ZoneId z) { return Clock.fixed(now, z); }

        @Override public Instant instant() { return now; }
    }

    @Bean
    @Primary
    Clock settableClock() { return CLOCK; }
}
