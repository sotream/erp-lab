package lab.erp.gateway.security;

import java.time.Duration;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.validation.annotation.Validated;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code erp.rate-limit.writes|sign-in.capacity|period}; defaults 60 per minute (design D5). */
@ConfigurationProperties("erp.rate-limit")
@Validated
record RateLimitProperties(@Valid @DefaultValue Limit writes, @Valid @DefaultValue Limit signIn) {

    record Limit(@Positive @DefaultValue("60") int capacity, @DefaultValue("1m") Duration period) {
        Limit {
            if (period.isZero() || period.isNegative()) {
                throw new IllegalArgumentException("erp.rate-limit period must be positive: " + period);
            }
        }
    }
}
