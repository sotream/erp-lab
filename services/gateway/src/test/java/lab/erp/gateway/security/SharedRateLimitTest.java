package lab.erp.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.testcontainers.containers.GenericContainer;
import reactor.core.publisher.Mono;

/** Spec rate-limits, "Instances share one allowance". */
class SharedRateLimitTest {

    @Test
    void twoInstancesShareOneBucket() {
        try (var redis = new GenericContainer<>("redis:8.4-alpine").withExposedPorts(6379)) {
            redis.start();
            var connections = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
            connections.afterPropertiesSet();
            var template = new ReactiveStringRedisTemplate(connections);
            var limit = new RateLimitProperties.Limit(2, Duration.ofMinutes(1));
            var passed = new AtomicInteger();
            var first = filter(template, limit);
            var second = filter(template, limit);

            var a = call(first, passed);
            var b = call(second, passed);
            var refused = call(first, passed);

            assertThat(passed).hasValue(2);
            assertThat(a.getResponse().getStatusCode()).isNull();
            assertThat(b.getResponse().getStatusCode()).isNull();
            assertThat(refused.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            connections.destroy();
        }
    }

    private static RateLimitFilter filter(ReactiveStringRedisTemplate template, RateLimitProperties.Limit limit) {
        return new RateLimitFilter(template, "test", Clock.systemUTC(), limit, x -> true, x -> Mono.just("user"));
    }

    private static MockServerWebExchange call(RateLimitFilter filter, AtomicInteger passed) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/x"));
        filter.filter(exchange, x -> Mono.fromRunnable(passed::incrementAndGet)).block();
        return exchange;
    }
}
