package lab.erp.gateway.web;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;

/**
 * Design D9: query strings can hold free text (names, emails), so no span or metric key value keeps one. Drops
 * any key value named like a query and cuts the query part off every other value that holds a URL.
 */
@Component
class QueryStrippingObservationFilter implements ObservationFilter {

    private static final Set<String> QUERY_KEYS = Set.of("url.query", "http.query");
    private static final Set<String> URL_KEYS = Set.of("http.url", "http.uri", "url.full", "uri", "url.path", "http.target");

    @Override
    public Observation.Context map(Observation.Context context) {
        strip(context, context.getLowCardinalityKeyValues().stream(), false);
        strip(context, context.getHighCardinalityKeyValues().stream(), true);
        return context;
    }

    private static void strip(Observation.Context context, Stream<KeyValue> values, boolean high) {
        values.toList().forEach(kv -> {
            String key = kv.getKey();
            String value = kv.getValue();
            if (QUERY_KEYS.contains(key)) {
                if (high) context.removeHighCardinalityKeyValue(key); else context.removeLowCardinalityKeyValue(key);
            } else if (URL_KEYS.contains(key) && value.contains("?")) {
                KeyValue cut = KeyValue.of(key, value.substring(0, value.indexOf('?')));
                if (high) context.addHighCardinalityKeyValue(cut); else context.addLowCardinalityKeyValue(cut);
            }
        });
    }

    /** Health checks and metric scrapes create no spans or HTTP series (no Boot 4.2 property does this). */
    @Bean
    static ObservationPredicate skipActuator() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext s
                && isActuator(s.getCarrier().getPath().value()));
    }

    private static boolean isActuator(String path) {
        return path.equals("/actuator") || path.startsWith("/actuator/");
    }
}
