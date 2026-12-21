package lab.erp.billing.contracts;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads a contract from contract-service with a client-credentials token (design D2, D4 answer table). */
@Component
class ContractClient {

    private static final Set<String> STATUSES = Set.of("DRAFT", "SIGNING", "SIGNED", "BUYING_OUT", "RETURNING", "CLOSED", "CANCELLED");

    private final UpstreamReader upstream;
    private final JsonMapper json;

    ContractClient(@Value("${contract-service.url}") String baseUrl, ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService clients, JsonMapper json, Clock clock, RestClient.Builder rest) {
        this.json = json;
        this.upstream = new UpstreamReader("contract-service", "CONTRACT_SERVICE_URL", "Contract not found", baseUrl,
                registrations, clients, json, clock, rest);
    }

    /** The contract, or null when it is unknown or its body fails the check (the event is skipped). */
    ContractData read(UUID id) {
        String body = upstream.read("/api/contracts/{id}", id);
        return body == null ? null : check(body);
    }

    /** Null when the body is unusable. */
    private ContractData check(String body) {
        try {
            JsonNode n = json.readTree(body);
            String status = n.path("status").asString(null);
            String name = n.path("customerName").asString(null);
            UUID customer = UUID.fromString(n.path("customerId").asString(null));
            JsonNode rows = n.path("schedule");
            if (status == null || !STATUSES.contains(status) || name == null || name.isEmpty() || name.length() > 250
                    || name.indexOf('\u0000') >= 0
                    || !rows.isArray() || rows.isEmpty() || rows.size() > 120) {
                return null;
            }
            List<ContractData.Row> out = new ArrayList<>();
            for (JsonNode r : rows) {
                if (!r.path("payment").isString() || !r.path("number").isInt()) return null;
                if (!PLAIN_DECIMAL.matcher(r.path("payment").asString(null)).matches()) return null;
                BigDecimal payment = new BigDecimal(r.path("payment").asString(null)); // string, never a double
                BigDecimal s = payment.stripTrailingZeros();
                LocalDate due = LocalDate.parse(r.path("dueDate").asString(null));
                int number = r.path("number").asInt();
                // numeric(19,2): at most 17 integer digits, 2 decimals
                if (payment.signum() <= 0 || s.scale() > 2 || s.precision() - s.scale() > 17
                        || due.getYear() < 1970 || due.getYear() > 2200) {
                    return null;
                }
                out.add(new ContractData.Row(number, due, payment, optPrincipal(r.path("principal"), payment)));
            }
            out.sort(java.util.Comparator.comparingInt(ContractData.Row::number));
            for (int i = 0; i < out.size(); i++) { // numbers are exactly 1..n, due dates never go back
                if (out.get(i).number() != i + 1 || i > 0 && out.get(i).dueDate().isBefore(out.get(i - 1).dueDate())) {
                    return null;
                }
            }
            BigDecimal listPrice = optAmount(n.path("vehicle").path("listPrice"));
            // optional terms: only a returned contract needs them; the listener checks them for ContractReturned
            return new ContractData(status, customer, name, out, optUuid(n.path("returnId")),
                    optUuid(n.path("vehicle").path("id")), optDate(n.path("startDate")),
                    n.path("kmPerYear").isInt() ? n.path("kmPerYear").asInt() : null, optMonthly(n.path("monthlyPayment")), swapIds(n.path("swaps")),
                    residual(n.path("residualValue"), listPrice), listPrice, buyoutDate(n.path("buyout").path("date")));
        } catch (RuntimeException e) {
            return null; // also covers a body that is not JSON
        }
    }

    /** String plain decimal of at most 2 places; null otherwise. */
    private static BigDecimal optAmount(JsonNode n) {
        return n.isString() && PLAIN_DECIMAL.matcher(n.asString(null)).matches() ? new BigDecimal(n.asString(null)) : null;
    }

    /** 0.00 up to the list price the lease was calculated on (design D8); null otherwise. */
    private static BigDecimal residual(JsonNode n, BigDecimal listPrice) {
        BigDecimal v = optAmount(n);
        return v == null || listPrice == null || v.compareTo(listPrice) > 0 ? null : v.setScale(2);
    }

    private static LocalDate buyoutDate(JsonNode n) {
        LocalDate d = optDate(n);
        return d == null || d.getYear() < 1970 || d.getYear() > 2200 ? null : d;
    }

    /** Plain decimal, no sign or exponent, numeric(19,2) shape; checked before new BigDecimal(...). */
    static final Pattern PLAIN_DECIMAL = Pattern.compile("[0-9]{1,17}(\\.[0-9]{1,2})?");

    /** String, above 0, at most 1,000,000.00 and 2 decimals (design D6); null otherwise. */
    private static BigDecimal optMonthly(JsonNode n) {
        try {
            if (!n.isString() || !PLAIN_DECIMAL.matcher(n.asString(null)).matches()) return null;
            BigDecimal v = new BigDecimal(n.asString(null));
            return v.signum() > 0 && v.compareTo(new BigDecimal("1000000.00")) <= 0 && v.stripTrailingZeros().scale() <= 2
                    ? v : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** String, 0.00 to 9,999,999,999.99 and not above the row's payment, scale 2 (design D6); null otherwise (not checked for ContractSigned). */
    private static BigDecimal optPrincipal(JsonNode n, BigDecimal payment) {
        try {
            if (!n.isString() || !PLAIN_DECIMAL.matcher(n.asString(null)).matches()) return null;
            BigDecimal v = new BigDecimal(n.asString(null));
            return v.compareTo(new BigDecimal("9999999999.99")) <= 0 && v.compareTo(payment) <= 0 ? v.setScale(2) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The listed swap ids; entries that are not UUIDs are left out (they can never match an event). */
    private static List<UUID> swapIds(JsonNode swaps) {
        List<UUID> ids = new ArrayList<>();
        for (JsonNode s : swaps) {
            UUID id = optUuid(s.path("swapId"));
            if (id != null) ids.add(id);
        }
        return ids;
    }

    private static UUID optUuid(JsonNode n) {
        try {
            return UUID.fromString(n.asString(null));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static LocalDate optDate(JsonNode n) {
        try {
            return LocalDate.parse(n.asString(null));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
