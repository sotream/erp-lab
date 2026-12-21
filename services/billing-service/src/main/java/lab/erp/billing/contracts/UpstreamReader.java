package lab.erp.billing.contracts;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * One upstream service read with Billing's client-credentials token (ADR 0011, design D8): timeouts, no redirects,
 * a body cap and a watchdog. Shared by {@link ContractClient} and {@link FleetClient} so both answer alike.
 */
final class UpstreamReader {

    private static final Logger log = LoggerFactory.getLogger(UpstreamReader.class);
    private static final int MAX_BODY = 1_000_000;
    // Closes a response whose body stalls: the JDK read timeout only covers the headers.
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "upstream-read-watchdog");
        t.setDaemon(true);
        return t;
    });

    private record Answer(int status, MediaType type, String body) {}

    private final RestClient client;
    private final JsonMapper json;
    private final Clock clock;
    private final String service;
    private final String urlSetting;
    private final String notFoundDetail;

    private volatile Instant lastRejectedLog = Instant.MIN;
    private volatile Instant lastNotFoundLog = Instant.MIN;

    UpstreamReader(String service, String urlSetting, String notFoundDetail, String baseUrl,
            ClientRegistrationRepository registrations, OAuth2AuthorizedClientService clients, JsonMapper json,
            Clock clock, RestClient.Builder rest) {
        this.service = service;
        this.urlSetting = urlSetting;
        this.notFoundDetail = notFoundDetail;
        this.json = json;
        this.clock = clock;
        var tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(rest.clone().requestFactory(factory())
                .configureMessageConverters(c -> c.addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
        var provider = new ClientCredentialsOAuth2AuthorizedClientProvider();
        provider.setAccessTokenResponseClient(tokenClient);
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
        manager.setAuthorizedClientProvider(provider);
        var oauth = new OAuth2ClientHttpRequestInterceptor(manager);
        oauth.setClientRegistrationIdResolver(request -> "contracts");
        oauth.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(clients));
        this.client = rest.clone().baseUrl(baseUrl).requestFactory(factory())
                .requestInterceptor((req, body, exec) -> { // the service token has no tenant: name the one being worked for
                    lab.erp.tenancy.TenantContext.current().ifPresent(t -> req.getHeaders().set("X-Tenant-Id", t));
                    return exec.execute(req, body);
                })
                .requestInterceptor(oauth).build();
    }

    private static JdkClientHttpRequestFactory factory() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        return factory;
    }

    /**
     * The body of a 200, or null for the service's specific 404 problem (the event is skipped). Anything else
     * throws, so the error handler retries the record.
     */
    String read(String uri, Object id) {
        Answer a;
        try {
            a = client.get().uri(uri, id).exchange((req, res) -> {
                var guard = WATCHDOG.schedule(res::close, 5, TimeUnit.SECONDS);
                try {
                    byte[] body = res.getBody().readNBytes(MAX_BODY + 1);
                    // too big is not an answer: "" fails the caller's check (or the 404 problem test)
                    String text = body.length > MAX_BODY ? "" : new String(body, java.nio.charset.StandardCharsets.UTF_8);
                    return new Answer(res.getStatusCode().value(), res.getHeaders().getContentType(), text);
                } finally {
                    guard.cancel(false);
                }
            });
        } catch (ClientAuthorizationException e) { // bad secret or unknown client at the token endpoint
            rejected("token endpoint refused the client");
            throw e;
        }
        if (a.status() == 200) return a.body();
        if (a.status() == 404) {
            if (isNotFoundProblem(a)) return null;
            Instant now = clock.instant();
            if (now.isAfter(lastNotFoundLog.plusSeconds(60))) {
                lastNotFoundLog = now;
                log.error("{} answered 404 without a '{}' problem; check {}", service, notFoundDetail, urlSetting);
            }
        } else if (a.status() == 401 || a.status() == 403) {
            rejected("HTTP " + a.status());
        }
        throw new IllegalStateException(service + " read answered HTTP " + a.status());
    }

    /** At most one ERROR a minute, so a wrong secret or role is visible without one line per retry. */
    private void rejected(String why) {
        Instant now = clock.instant();
        if (now.isAfter(lastRejectedLog.plusSeconds(60))) {
            lastRejectedLog = now;
            log.error("billing-service role or secret rejected by {} ({})", service, why);
        }
    }

    private boolean isNotFoundProblem(Answer a) {
        if (a.type() == null || !MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(a.type())) return false;
        try {
            return notFoundDetail.equals(json.readTree(a.body()).path("detail").asString(null));
        } catch (RuntimeException e) {
            return false;
        }
    }
}
