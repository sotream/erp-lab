package lab.erp.contract.observability;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Observation rules (add-observability D3, D9). Same file in every service; there is no shared library for it.
 * Query strings carry free text (customer search takes names and emails), so no span or metric shows one.
 */
@Configuration(proxyBeanMethods = false)
class ObservationConfig {

    // Keys the Spring 7.1 server and client conventions use (http.url, uri; the gateway adds http.uri) plus the OTel names (url.query, url.full).
    private static final Set<String> QUERY_KEYS = Set.of("url.query", "http.query");
    private static final Set<String> URL_KEYS = Set.of("http.url", "http.uri", "url.full", "uri", "url.path", "http.target");

    /** Removes a query-valued key and cuts the query off every URL-like value (server, client and gateway alike). */
    @Bean
    ObservationFilter stripQueryString() {
        return context -> {
            for (KeyValue kv : context.getLowCardinalityKeyValues()) {
                if (QUERY_KEYS.contains(kv.getKey())) context.removeLowCardinalityKeyValue(kv.getKey());
                else if (URL_KEYS.contains(kv.getKey()) && kv.getValue().indexOf('?') >= 0) {
                    context.addLowCardinalityKeyValue(cut(kv));
                }
            }
            for (KeyValue kv : context.getHighCardinalityKeyValues()) {
                if (QUERY_KEYS.contains(kv.getKey())) context.removeHighCardinalityKeyValue(kv.getKey());
                else if (URL_KEYS.contains(kv.getKey()) && kv.getValue().indexOf('?') >= 0) {
                    context.addHighCardinalityKeyValue(cut(kv));
                }
            }
            return context;
        };
    }

    private static KeyValue cut(KeyValue kv) {
        return KeyValue.of(kv.getKey(), kv.getValue().substring(0, kv.getValue().indexOf('?')));
    }

    /** Health checks and metric scrapes create no spans or HTTP series (no Boot 4.2 property does this). */
    @Bean
    ObservationPredicate skipActuator() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext s
                && isActuator(s.getCarrier().getRequestURI()));
    }

    private static boolean isActuator(String path) {
        return path.equals("/actuator") || path.startsWith("/actuator/");
    }
}
