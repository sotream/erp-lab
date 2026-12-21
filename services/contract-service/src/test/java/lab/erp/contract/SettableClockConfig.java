package lab.erp.contract;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Test-only clock in Europe/Berlin that a test can move: {@code SettableClockConfig.CLOCK.setDate("2026-12-15")}. */
@TestConfiguration(proxyBeanMethods = false)
public class SettableClockConfig {

    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    public static final SettableClock CLOCK = new SettableClock();

    public static final class SettableClock extends Clock {
        private volatile Instant now;
        private final ZoneId zone;

        SettableClock() { this(BERLIN); setDate("2026-12-15"); }

        private SettableClock(ZoneId zone) { this.zone = zone; }

        /** Sets "now" to 10:00 Berlin time on that date. */
        public void setDate(String isoDate) {
            now = LocalDate.parse(isoDate).atTime(10, 0).atZone(BERLIN).toInstant();
        }

        /** Sets "now" to an exact instant, for Berlin-versus-UTC date checks. */
        public void setInstant(Instant instant) { now = instant; }

        @Override public ZoneId getZone() { return zone; }

        @Override public Clock withZone(ZoneId z) { return Clock.fixed(now, z); }

        @Override public Instant instant() { return now; }
    }

    @Bean
    @Primary
    Clock settableClock() { return CLOCK; }
}
