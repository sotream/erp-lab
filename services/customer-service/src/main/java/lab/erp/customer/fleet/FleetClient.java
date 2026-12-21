package lab.erp.customer.fleet;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Looks a vehicle up in fleet-service with the caller's own token (design D3). Runs on the request thread,
 * so the interceptor can read the current request. No retry or circuit breaker.
 */
@Component
public class FleetClient {

    private static final Logger log = LoggerFactory.getLogger(FleetClient.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Vehicle(UUID id, String vin, String make, String model, BigDecimal listPrice, String status) {}

    private final RestClient client;

    FleetClient(@Value("${fleet-service.url}") String baseUrl, RestClient.Builder rest) {
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.client = rest.clone()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor((req, body, exec) -> {
                    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
                        String auth = a.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
                        if (auth != null) req.getHeaders().set(HttpHeaders.AUTHORIZATION, auth);
                    }
                    return exec.execute(req, body);
                })
                .build();
    }

    /** Empty when Fleet answers 404; throws 503 for anything unexpected. */
    public Optional<Vehicle> find(UUID id) {
        try {
            Vehicle v = client.get().uri("/api/fleet/vehicles/{id}", id).retrieve().body(Vehicle.class);
            if (v == null || v.listPrice() == null || v.status() == null) {
                log.warn("Fleet lookup returned an incomplete vehicle");
                throw unavailable();
            }
            return Optional.of(v);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            // class name only: messages carry URLs and bodies; 401/403 here mean a misconfiguration
            log.warn("Fleet lookup failed: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static ErrorResponseException unavailable() {
        return new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE,
                ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Fleet service is unavailable"),
                null);
    }
}
