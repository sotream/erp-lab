package lab.erp.fleet.vehicle;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Settable UTC clock for tests; starts at 2026-06-15T10:00:00Z. Reset it in @BeforeEach. */
public final class MutableClock extends Clock {

    public static final Instant DEFAULT = Instant.parse("2026-06-15T10:00:00Z");

    private volatile Instant now = DEFAULT;

    public void set(String instant) {
        now = Instant.parse(instant);
    }

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }
    }
}
