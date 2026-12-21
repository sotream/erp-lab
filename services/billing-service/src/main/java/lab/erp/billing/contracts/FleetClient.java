package lab.erp.billing.contracts;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads a return from fleet-service with the same service token and hardening as the contract read (design D8). */
@Component
class FleetClient {

    private static final BigDecimal MAX_DAMAGE = new BigDecimal("20000.00");

    private final UpstreamReader upstream;
    private final UpstreamReader swaps;
    private final JsonMapper json;

    FleetClient(@Value("${fleet-service.url}") String baseUrl, ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clients, JsonMapper json, Clock clock, RestClient.Builder rest) {
        this.json = json;
        this.upstream = new UpstreamReader("fleet-service", "FLEET_SERVICE_URL", "Return not found", baseUrl,
                registrations, clients, json, clock, rest);
        this.swaps = new UpstreamReader("fleet-service", "FLEET_SERVICE_URL", "Swap not found", baseUrl,
                registrations, clients, json, clock, rest);
    }

    /** The swap, or null when it is unknown or its body fails the check (the event is skipped). */
    FleetSwap swap(UUID id) {
        String body = swaps.read("/api/fleet/swaps/{id}", id);
        return body == null ? null : checkSwap(body);
    }

    /** Null when the body is unusable; same km and damage rules as a return. */
    private FleetSwap checkSwap(String body) {
        try {
            JsonNode n = json.readTree(body);
            UUID id = UUID.fromString(n.path("id").asString(null));
            UUID contract = UUID.fromString(n.path("contractId").asString(null));
            LocalDate date = LocalDate.parse(n.path("swapDate").asString(null));
            if (!n.path("startKm").isInt() || !n.path("odometerKm").isInt()) return null;
            int startKm = n.path("startKm").asInt(), odometer = n.path("odometerKm").asInt();
            int priorKm = priorKm(n);
            List<FleetReturn.Damage> damages = damages(n.path("damages"));
            if (priorKm < 0 || damages == null || startKm < 0 || startKm > odometer || odometer > 2_000_000
                    || date.getYear() < 1970 || date.getYear() > 2200) {
                return null;
            }
            return new FleetSwap(id, contract, date, startKm, odometer, priorKm, damages);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Absent from an older Fleet: 0; -1 when present and not an int from 0 to 2,000,000. */
    private static int priorKm(JsonNode n) {
        JsonNode prior = n.path("priorKm");
        if (prior.isMissingNode()) return 0;
        return prior.isInt() && prior.asInt() >= 0 && prior.asInt() <= 2_000_000 ? prior.asInt() : -1;
    }

    /** Null when the lines are unusable. */
    private static List<FleetReturn.Damage> damages(JsonNode lines) {
        if (!lines.isArray() || lines.size() > 10) return null;
        List<FleetReturn.Damage> damages = new ArrayList<>();
        for (JsonNode l : lines) {
            String text = l.path("description").asString(null);
            if (text == null || text.isEmpty() || text.length() > 200 || text.indexOf('\u0000') >= 0
                    || !l.path("amount").isString()
                    || !ContractClient.PLAIN_DECIMAL.matcher(l.path("amount").asString(null)).matches()) {
                return null;
            }
            BigDecimal amount = new BigDecimal(l.path("amount").asString(null)); // string, never a double
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2 || amount.compareTo(MAX_DAMAGE) > 0) {
                return null;
            }
            damages.add(new FleetReturn.Damage(text, amount.setScale(2)));
        }
        return damages;
    }

    /** The return, or null when it is unknown or its body fails the check (the event is skipped). */
    FleetReturn read(UUID id) {
        String body = upstream.read("/api/fleet/returns/{id}", id);
        return body == null ? null : check(body);
    }

    /** Null when the body is unusable. */
    private FleetReturn check(String body) {
        try {
            JsonNode n = json.readTree(body);
            UUID id = UUID.fromString(n.path("id").asString(null));
            UUID contract = UUID.fromString(n.path("contractId").asString(null));
            UUID vehicle = UUID.fromString(n.path("vehicleId").asString(null));
            LocalDate date = LocalDate.parse(n.path("returnDate").asString(null));
            if (!n.path("startKm").isInt() || !n.path("odometerKm").isInt()) return null;
            int startKm = n.path("startKm").asInt(), odometer = n.path("odometerKm").asInt();
            int priorKm = priorKm(n);
            List<FleetReturn.Damage> damages = damages(n.path("damages"));
            if (priorKm < 0 || damages == null || startKm < 0 || startKm > odometer || odometer > 2_000_000
                    || date.getYear() < 1970 || date.getYear() > 2200) {
                return null;
            }
            return new FleetReturn(id, contract, vehicle, date, startKm, odometer, priorKm, damages);
        } catch (RuntimeException e) {
            return null; // also covers a body that is not JSON
        }
    }
}
