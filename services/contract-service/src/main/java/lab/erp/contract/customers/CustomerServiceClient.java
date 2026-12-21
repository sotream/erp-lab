package lab.erp.contract.customers;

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

/** Reads applications and customers from customer-service with the caller's own token (design D3). */
@Component
public class CustomerServiceClient {

    private static final Logger log = LoggerFactory.getLogger(CustomerServiceClient.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Vehicle(UUID id, String vin, String make, String model, BigDecimal listPrice) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Application(UUID id, UUID customerId, Vehicle vehicle, Integer termMonths, BigDecimal downPayment,
                              String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Customer(UUID id, String kind, String firstName, String lastName, String companyName) {
        /** The display name only: no other personal data is read on. */
        public String displayName() {
            if ("COMPANY".equals(kind)) return blank(companyName) ? null : companyName.strip();
            if ("PERSON".equals(kind) && !blank(firstName) && !blank(lastName)) {
                return firstName.strip() + " " + lastName.strip();
            }
            return null;
        }

        private static boolean blank(String s) {
            return s == null || s.isBlank();
        }
    }

    private final RestClient client;

    CustomerServiceClient(@Value("${customer-service.url}") String baseUrl, RestClient.Builder rest) {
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

    /** Empty when the application does not exist; 503 for anything unexpected. */
    public Optional<Application> application(UUID id) {
        Application a = fetch("/api/applications/{id}", id, Application.class);
        if (a == null) return Optional.empty();
        if (a.customerId() == null || a.vehicle() == null || a.vehicle().id() == null
                || a.vehicle().listPrice() == null || a.termMonths() == null || a.downPayment() == null
                || a.status() == null || tooPrecise(a.vehicle().listPrice()) || tooPrecise(a.downPayment())) {
            throw incomplete();
        }
        return Optional.of(a);
    }

    private static boolean tooPrecise(BigDecimal v) {
        return v.stripTrailingZeros().scale() > 2;
    }

    /** A missing customer is inconsistent data, so it is a 503 as well. */
    public Customer customer(UUID id) {
        Customer c = fetch("/api/customers/{id}", id, Customer.class);
        if (c == null || c.displayName() == null) throw incomplete();
        return c;
    }

    private <T> T fetch(String path, UUID id, Class<T> type) {
        try {
            T body = client.get().uri(path, id).retrieve().body(type);
            if (body == null) throw incomplete();
            return body;
        } catch (HttpClientErrorException.NotFound e) {
            if (type == Application.class) return null;
            log.warn("Customer lookup: not found");
            throw unavailable();
        } catch (RestClientException e) {
            // class name only: messages carry URLs and bodies; 401/403 here mean a misconfiguration
            log.warn("Customer-service lookup failed: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static ErrorResponseException incomplete() {
        log.warn("Customer-service answer was incomplete");
        return unavailable();
    }

    private static ErrorResponseException unavailable() {
        return new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE,
                ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Customer service is unavailable"),
                null);
    }
}
