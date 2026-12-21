package lab.erp.gateway.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Design D5: one INFO line per routed request, written after the response completes: route id, method, status,
 * duration, and the tenant id set by TenantFilter. No path, query, header or cookie. The trace id comes from the MDC (context propagation is on).
 */
@Component
class AccessLogFilter implements GlobalFilter, Ordered {

    private static final Logger ACCESS = LoggerFactory.getLogger("lab.erp.gateway.access");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long start = System.nanoTime();
        int[] errorStatus = {0};
        return chain.filter(exchange).doOnError(e -> errorStatus[0] =
                e instanceof ResponseStatusException r ? r.getStatusCode().value() : 500).doFinally(signal -> {
            Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            var status = exchange.getResponse().getStatusCode();
            ACCESS.info("route={} tenant={} method={} status={} duration={}ms",
                    route == null ? "-" : route.getId(),
                    exchange.getRequest().getHeaders().getFirst("X-Tenant-Id"),
                    exchange.getRequest().getMethod(),
                    status != null ? status.value() : errorStatus[0] != 0 ? errorStatus[0] : "-",
                    (System.nanoTime() - start) / 1_000_000);
        });
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 1; // wraps NettyRoutingFilter, which runs at LOWEST_PRECEDENCE
    }
}
