package lab.erp.billing.contracts;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * One JDK HttpServer playing the Keycloak token endpoint (a new JWT per call, client credentials checked) and
 * contract-service ({@code GET /api/contracts/{id}}, answers chosen per contract id by the test).
 */
final class ContractStub {

    static final String CLIENT_ID = "erp-billing";
    static final String CLIENT_SECRET = "test-billing-secret";

    record Read(UUID contractId, int attempt, String bearer) {}

    record Answer(int status, String contentType, String body, String location) {
        static Answer ok(String json) { return new Answer(200, "application/json", json, null); }
        static Answer status(int s) { return new Answer(s, "application/problem+json", "{\"status\":" + s + "}", null); }
        static Answer redirect(String location) { return new Answer(302, null, "", location); }
        static Answer notFoundProblem() {
            return new Answer(404, "application/problem+json",
                    "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"detail\":\"Contract not found\"}", null);
        }
        static Answer returnNotFound() {
            return new Answer(404, "application/problem+json",
                    "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"detail\":\"Return not found\"}", null);
        }
        static Answer swapNotFound() {
            return new Answer(404, "application/problem+json",
                    "{\"type\":\"about:blank\",\"title\":\"Not Found\",\"status\":404,\"detail\":\"Swap not found\"}", null);
        }
        static Answer plain404() { return new Answer(404, "text/html", "<html>Not Found</html>", null); }
    }

    /** One read of {@code GET /api/fleet/returns/{id}} (design D8). */
    record FleetRead(UUID returnId, int attempt, String bearer) {}

    /** One read of {@code GET /api/fleet/swaps/{id}} (swap-invoice spec "The swap read is checked"). */
    record SwapRead(UUID swapId, int attempt, String bearer) {}

    private final HttpServer server;
    private final Map<UUID, Function<SwapRead, Answer>> swapResponders = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicInteger> swapAttempts = new ConcurrentHashMap<>();
    final List<SwapRead> swapReads = new CopyOnWriteArrayList<>();
    private final Map<UUID, Function<FleetRead, Answer>> fleetResponders = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicInteger> fleetAttempts = new ConcurrentHashMap<>();
    final List<FleetRead> fleetReads = new CopyOnWriteArrayList<>();
    private final Map<UUID, Function<Read, Answer>> responders = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicInteger> attempts = new ConcurrentHashMap<>();
    final List<Read> reads = new CopyOnWriteArrayList<>();
    /** The traceparent header of each read, "" when absent (add-observability task 2.1). */
    final Map<UUID, List<String>> contractTraceparents = new ConcurrentHashMap<>();
    final Map<UUID, List<String>> returnTraceparents = new ConcurrentHashMap<>();
    final List<String> issuedTokens = new CopyOnWriteArrayList<>();
    final List<String> tokenRequests = new CopyOnWriteArrayList<>();
    final AtomicInteger tokenCalls = new AtomicInteger();
    final AtomicInteger elsewhereHits = new AtomicInteger();
    /** While set, the token endpoint refuses the client as if the secret were wrong. */
    final java.util.concurrent.atomic.AtomicBoolean rejectTokens = new java.util.concurrent.atomic.AtomicBoolean();

    ContractStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/realms/erp-lab/protocol/openid-connect/token", this::token);
        server.createContext("/api/contracts/", this::contract);
        server.createContext("/api/fleet/returns/", this::fleetReturn);
        server.createContext("/api/fleet/swaps/", this::fleetSwap);
        server.createContext("/elsewhere", x -> { elsewhereHits.incrementAndGet(); send(x, Answer.ok("{}")); });
        server.start();
    }

    String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    /** Contracts without a responder answer with the real "Contract not found" problem. */
    void on(UUID id, Function<Read, Answer> responder) { responders.put(id, responder); }

    void always(UUID id, Answer a) { on(id, r -> a); }

    /** Returns without a responder answer with Fleet's real 404 "Return not found". */
    void onReturn(UUID returnId, Function<FleetRead, Answer> responder) { fleetResponders.put(returnId, responder); }

    void alwaysReturn(UUID returnId, Answer a) { onReturn(returnId, r -> a); }

    int fleetReadsOf(UUID returnId) { return (int) fleetReads.stream().filter(r -> r.returnId().equals(returnId)).count(); }

    /** Swaps without a responder answer with Fleet's real 404 "Swap not found". */
    void onSwap(UUID swapId, Function<SwapRead, Answer> responder) { swapResponders.put(swapId, responder); }

    void alwaysSwap(UUID swapId, Answer a) { onSwap(swapId, r -> a); }

    int swapReadsOf(UUID swapId) { return (int) swapReads.stream().filter(r -> r.swapId().equals(swapId)).count(); }

    void clear() { responders.clear(); fleetResponders.clear(); swapResponders.clear(); rejectTokens.set(false); }

    int readsOf(UUID id) { return (int) reads.stream().filter(r -> r.contractId().equals(id)).count(); }

    private void contract(HttpExchange x) throws IOException {
        UUID id = UUID.fromString(x.getRequestURI().getPath().substring("/api/contracts/".length()));
        String auth = x.getRequestHeaders().getFirst("Authorization");
        String bearer = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "";
        int attempt = attempts.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
        Read read = new Read(id, attempt, bearer);
        contractTraceparents.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>())
                .add(String.valueOf(x.getRequestHeaders().getFirst("traceparent")).replace("null", ""));
        reads.add(read);
        var responder = responders.get(id);
        send(x, responder == null ? Answer.notFoundProblem() : responder.apply(read));
    }

    private void fleetReturn(HttpExchange x) throws IOException {
        UUID id = UUID.fromString(x.getRequestURI().getPath().substring("/api/fleet/returns/".length()));
        String auth = x.getRequestHeaders().getFirst("Authorization");
        String bearer = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "";
        int attempt = fleetAttempts.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
        FleetRead read = new FleetRead(id, attempt, bearer);
        returnTraceparents.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>())
                .add(String.valueOf(x.getRequestHeaders().getFirst("traceparent")).replace("null", ""));
        fleetReads.add(read);
        var responder = fleetResponders.get(id);
        send(x, responder == null ? Answer.returnNotFound() : responder.apply(read));
    }

    private void fleetSwap(HttpExchange x) throws IOException {
        UUID id = UUID.fromString(x.getRequestURI().getPath().substring("/api/fleet/swaps/".length()));
        String auth = x.getRequestHeaders().getFirst("Authorization");
        String bearer = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "";
        int attempt = swapAttempts.computeIfAbsent(id, k -> new AtomicInteger()).incrementAndGet();
        SwapRead read = new SwapRead(id, attempt, bearer);
        swapReads.add(read);
        var responder = swapResponders.get(id);
        send(x, responder == null ? Answer.swapNotFound() : responder.apply(read));
    }

    private void token(HttpExchange x) throws IOException {
        String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String basic = x.getRequestHeaders().getFirst("Authorization");
        tokenRequests.add((basic == null ? "" : basic) + " " + body);
        boolean basicOk = basic != null && basic.equals("Basic " + Base64.getEncoder()
                .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8)));
        boolean formOk = body.contains("client_id=" + CLIENT_ID) && body.contains("client_secret=" + CLIENT_SECRET);
        if (rejectTokens.get() || !body.contains("grant_type=client_credentials") || !(basicOk || formOk)) {
            send(x, new Answer(401, "application/json", "{\"error\":\"invalid_client\"}", null));
            return;
        }
        int n = tokenCalls.incrementAndGet();
        String jwt = jwt(n);
        issuedTokens.add(jwt);
        send(x, Answer.ok("{\"access_token\":\"" + jwt + "\",\"token_type\":\"Bearer\",\"expires_in\":300}"));
    }

    private static String jwt(int n) {
        long exp = System.currentTimeMillis() / 1000 + 300;
        String payload = "{\"iss\":\"http://localhost:8180/realms/erp-lab\",\"azp\":\"" + CLIENT_ID + "\","
                + "\"preferred_username\":\"service-account-erp-billing\",\"jti\":\"" + UUID.randomUUID() + "-" + n
                + "\",\"exp\":" + exp + ",\"realm_access\":{\"roles\":[\"billing-service\"]}}";
        var enc = Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".c2ln";
    }

    static String payloadOf(String jwt) {
        return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange x, Answer a) throws IOException {
        byte[] b = a.body().getBytes(StandardCharsets.UTF_8);
        if (a.contentType() != null) x.getResponseHeaders().set("Content-Type", a.contentType());
        if (a.location() != null) x.getResponseHeaders().set("Location", a.location());
        x.sendResponseHeaders(a.status(), b.length == 0 ? -1 : b.length);
        if (b.length > 0) x.getResponseBody().write(b);
        x.close();
    }

    // ---- canned contract bodies ----

    /**
     * One schedule row. {@code principal} is the value sent as a JSON string, default "1.00"; {@code principalJson}, when
     * set, is sent instead as a raw JSON literal; a row with neither has no {@code principal} field.
     */
    record Row(Integer number, String dueDate, String payment, String principal, String interest, String balance,
            String principalJson) {
        Row(Integer number, String dueDate, String payment) { this(number, dueDate, payment, "1.00", "10.00", "1.00", null); }

        Row withPrincipal(String value) { return new Row(number, dueDate, payment, value, interest, balance, null); }

        /** A row without the {@code principal} field. */
        Row withoutPrincipal() { return new Row(number, dueDate, payment, null, interest, balance, null); }

        /** A row whose principal is the raw JSON literal, e.g. {@code "\"1e3\""} or {@code 1.00} (a number). */
        Row withPrincipalJson(String literal) { return new Row(number, dueDate, payment, null, interest, balance, literal); }

        String principalOrZero() { return principal == null ? "0.00" : principal; }
    }

    private static String rowJson(Row r, boolean skipNulls) {
        List<String> f = new ArrayList<>();
        if (r.number() != null || !skipNulls) f.add("\"number\":" + r.number());
        if (r.dueDate() != null || !skipNulls) f.add("\"dueDate\":" + (r.dueDate() == null ? "null" : "\"" + r.dueDate() + "\""));
        if (r.payment() != null || !skipNulls) f.add("\"payment\":" + (r.payment() == null ? "null" : "\"" + r.payment() + "\""));
        f.add("\"interest\":\"" + r.interest() + "\"");
        if (r.principalJson() != null) f.add("\"principal\":" + r.principalJson());
        else if (r.principal() != null) f.add("\"principal\":\"" + r.principal() + "\"");
        f.add("\"balance\":\"" + r.balance() + "\"");
        return "{" + String.join(",", f) + "}";
    }

    static String contract(UUID id, String status, UUID customerId, String name, List<Row> rows) {
        List<String> rs = new ArrayList<>();
        for (Row r : rows) rs.add(rowJson(r, true));
        List<String> top = new ArrayList<>();
        top.add("\"id\":\"" + id + "\"");
        if (customerId != null) top.add("\"customerId\":\"" + customerId + "\"");
        if (name != null) top.add("\"customerName\":\"" + name + "\"");
        if (status != null) top.add("\"status\":\"" + status + "\"");
        top.add("\"termMonths\":" + rows.size() + ",\"downPayment\":\"4800.00\",\"residualValue\":\"7200.00\","
                + "\"startDate\":\"2027-01-01\",\"vehicle\":{\"vin\":\"WVWZZZ1JZXW000001\"},\"version\":3");
        top.add("\"schedule\":[" + String.join(",", rs) + "]");
        return "{" + String.join(",", top) + "}";
    }

    private static List<Row> workedExample;

    /**
     * 48 rows from start 2027-01-01 with the real payment, interest, principal and balance of
     * {@code frontend/fixtures/quote-worked-example.json} (47 x 316.67, then 316.75; principal sums to 12000.00).
     */
    static synchronized List<Row> workedExampleRows() {
        if (workedExample == null) {
            try {
                var schedule = tools.jackson.databind.json.JsonMapper.builder().build()
                        .readTree(java.nio.file.Files.readString(java.nio.file.Path.of("../../frontend/fixtures/quote-worked-example.json")))
                        .get("schedule");
                List<Row> rows = new ArrayList<>();
                for (var r : schedule) {
                    rows.add(new Row(r.get("number").asInt(), r.get("dueDate").asString(), r.get("payment").asString(),
                            r.get("principal").asString(), r.get("interest").asString(), r.get("balance").asString(), null));
                }
                workedExample = List.copyOf(rows);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return workedExample;
    }

    /** Rows {@code number} in {@code [from, to]} of the worked example, as a sum of their stored principal. */
    static java.math.BigDecimal principalSum(List<Row> rows, int from, int to) {
        return rows.stream().filter(r -> r.number() >= from && r.number() <= to)
                .map(r -> new java.math.BigDecimal(r.principalOrZero())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
    }

    /** 12 rows of a 0 % contract from start 2027-01-01: payment 100.00, interest 0.00, principal 100.00. */
    static List<Row> zeroRateRows() {
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            rows.add(new Row(i, java.time.LocalDate.of(2027, 1, 1).plusMonths(i).toString(), "100.00", "100.00", "0.00",
                    String.format("%d.00", (12 - i) * 100), null));
        }
        return rows;
    }

    /** 100.00, or the principal itself when larger (a principal never exceeds its payment). */
    private static String paymentFor(String principal) {
        return new java.math.BigDecimal(principal).max(new java.math.BigDecimal("100.00")).toPlainString();
    }

    /** One row per given principal (payment 100.00, or the principal when larger), due monthly from 2027-02-01. */
    static List<Row> rowsWithPrincipals(String... principals) {
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i <= principals.length; i++) {
            rows.add(new Row(i, java.time.LocalDate.of(2027, 1, 1).plusMonths(i).toString(), paymentFor(principals[i - 1]), principals[i - 1], "10.00",
                    "1.00", null));
        }
        return rows;
    }

    /** The rows with row {@code number} replaced by {@code f(row)}. */
    static List<Row> replacing(List<Row> rows, int number, java.util.function.UnaryOperator<Row> f) {
        return rows.stream().map(r -> r.number() == number ? f.apply(r) : r).toList();
    }

    /** n rows of 100.00 due monthly from 2027-02-01. */
    static List<Row> simpleRows(int n) {
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            rows.add(new Row(i, java.time.LocalDate.of(2027, 1, 1).plusMonths(i).toString(), "100.00"));
        }
        return rows;
    }

    // ---- canned bodies of the vehicle-return change ----

    /** Contract as billing reads it after the return: terms, vehicle id and returnId; null drops the field. */
    static String contractAfterReturn(UUID id, String status, UUID returnId, UUID vehicleId, String startDate,
            Integer kmPerYear, List<Row> rows) {
        return contractAfterReturn(id, status, returnId, vehicleId, startDate, kmPerYear, rows, "\"316.67\"");
    }

    /** As above with the contract's {@code monthlyPayment} as a raw JSON literal ("316.67" quoted, 316.67 bare); null drops it. */
    static String contractAfterReturn(UUID id, String status, UUID returnId, UUID vehicleId, String startDate,
            Integer kmPerYear, List<Row> rows, String monthlyPaymentJson) {
        List<String> top = new ArrayList<>();
        top.add("\"id\":\"" + id + "\"");
        top.add("\"customerId\":\"" + UUID.randomUUID() + "\",\"customerName\":\"Return Leasing GmbH\"");
        top.add("\"status\":\"" + status + "\"");
        if (returnId != null) top.add("\"returnId\":\"" + returnId + "\"");
        if (startDate != null) top.add("\"startDate\":\"" + startDate + "\"");
        if (kmPerYear != null) top.add("\"kmPerYear\":" + kmPerYear);
        if (monthlyPaymentJson != null) top.add("\"monthlyPayment\":" + monthlyPaymentJson);
        top.add("\"termMonths\":" + rows.size() + ",\"downPayment\":\"4800.00\",\"residualValue\":\"7200.00\","
                + "\"vehicle\":{\"id\":\"" + vehicleId + "\",\"vin\":\"WVWZZZ1JZXW000001\"},\"version\":5");
        List<String> rs = new ArrayList<>();
        for (Row r : rows) rs.add(rowJson(r, false));
        top.add("\"schedule\":[" + String.join(",", rs) + "]");
        return "{" + String.join(",", top) + "}";
    }

    record Damage(String description, String amount) {}

    /** Fleet's return (vehicle-return spec "Read a return"); the contract and vehicle ids are the caller's choice. */
    static String fleetReturn(UUID returnId, UUID contractId, UUID vehicleId, String returnDate, int startKm,
            int odometerKm, List<Damage> damages) {
        return fleetReturn(returnId, contractId, vehicleId, returnDate, startKm, odometerKm, damages, "0");
    }

    /** As above with Fleet's {@code priorKm} as a raw JSON literal ({@code 7500}, {@code "abc"}); null drops the field. */
    static String fleetReturn(UUID returnId, UUID contractId, UUID vehicleId, String returnDate, int startKm,
            int odometerKm, List<Damage> damages, String priorKmJson) {
        java.math.BigDecimal total = damages.stream().map(d -> new java.math.BigDecimal(d.amount()))
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add).setScale(2);
        List<String> ds = damages.stream()
                .map(d -> "{\"description\":\"" + d.description() + "\",\"amount\":\"" + d.amount() + "\"}").toList();
        return "{\"id\":\"" + returnId + "\",\"vehicleId\":\"" + vehicleId + "\",\"contractId\":\"" + contractId
                + "\",\"returnDate\":\"" + returnDate + "\",\"startKm\":" + startKm + ",\"odometerKm\":" + odometerKm
                + ",\"kmDriven\":" + (odometerKm - startKm)
                + (priorKmJson == null ? "" : ",\"priorKm\":" + priorKmJson) + ",\"damages\":[" + String.join(",", ds)
                + "],\"damagesTotal\":\"" + total.toPlainString() + "\",\"status\":\"RECORDED\","
                + "\"recordedBy\":\"fleet-manager\",\"recordedAt\":\"" + returnDate + "T09:30:00Z\",\"completedAt\":null}";
    }

    // ---- canned bodies of the vehicle-swap change ----

    /**
     * Contract as billing reads it for a swap: terms and the {@code swaps} list (oldest first) with the given ids; null
     * {@code startDate} or {@code kmPerYear} drops the field.
     */
    static String contractWithSwaps(UUID id, String status, UUID customerId, String name, String startDate, Integer kmPerYear,
            List<Row> rows, UUID... swapIds) {
        List<String> top = new ArrayList<>();
        top.add("\"id\":\"" + id + "\"");
        top.add("\"customerId\":\"" + customerId + "\",\"customerName\":\"" + name + "\"");
        top.add("\"status\":\"" + status + "\"");
        if (startDate != null) top.add("\"startDate\":\"" + startDate + "\"");
        if (kmPerYear != null) top.add("\"kmPerYear\":" + kmPerYear);
        top.add("\"monthlyPayment\":\"316.67\"");
        top.add("\"termMonths\":" + rows.size() + ",\"downPayment\":\"4800.00\",\"residualValue\":\"7200.00\","
                + "\"vehicle\":{\"id\":\"" + UUID.randomUUID() + "\",\"vin\":\"WVWZZZ1JZXW000002\"},\"version\":6");
        List<String> rs = new ArrayList<>();
        for (Row r : rows) rs.add(rowJson(r, false));
        top.add("\"schedule\":[" + String.join(",", rs) + "]");
        List<String> ss = new ArrayList<>();
        for (UUID s : swapIds) {
            ss.add("{\"swapId\":\"" + s + "\",\"swapDate\":\"2027-05-10\",\"oldVehicle\":{\"id\":\"" + UUID.randomUUID()
                    + "\",\"vin\":\"WVWZZZ1JZXW000001\"},\"newVehicle\":{\"id\":\"" + UUID.randomUUID()
                    + "\",\"vin\":\"WVWZZZ1JZXW000002\"},\"odometerKm\":7512,\"newStartKm\":300}");
        }
        top.add("\"swaps\":[" + String.join(",", ss) + "]");
        return "{" + String.join(",", top) + "}";
    }

    /** Fleet's swap (vehicle-swap spec "Read a swap"); {@code priorKmJson} is a raw JSON literal, null drops the field. */
    static String fleetSwap(UUID swapId, UUID contractId, String swapDate, int startKm, int odometerKm, String priorKmJson,
            List<Damage> damages) {
        java.math.BigDecimal total = damages.stream().map(d -> new java.math.BigDecimal(d.amount()))
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add).setScale(2);
        List<String> ds = damages.stream()
                .map(d -> "{\"description\":\"" + d.description() + "\",\"amount\":\"" + d.amount() + "\"}").toList();
        return "{\"id\":\"" + swapId + "\",\"contractId\":\"" + contractId + "\",\"oldVehicleId\":\"" + UUID.randomUUID()
                + "\",\"newVehicleId\":\"" + UUID.randomUUID() + "\",\"swapDate\":\"" + swapDate + "\",\"startKm\":" + startKm
                + ",\"odometerKm\":" + odometerKm + ",\"kmDriven\":" + (odometerKm - startKm)
                + (priorKmJson == null ? "" : ",\"priorKm\":" + priorKmJson) + ",\"newStartKm\":300,\"damages\":["
                + String.join(",", ds) + "],\"damagesTotal\":\"" + total.toPlainString()
                + "\",\"oldVehicleStatus\":\"" + (damages.isEmpty() ? "IN_STOCK" : "IN_SERVICE") + "\","
                + "\"recordedBy\":\"fleet-manager\",\"recordedAt\":\"" + swapDate + "T09:30:00Z\"}";
    }

    // ---- canned bodies of the vehicle-buyout change ----

    static final String BUYOUT_NAME = "Buyout Leasing GmbH";

    /**
     * Contract as billing reads it for a buyout (detail of contract-service): terms, vehicle with {@code listPrice}, and the
     * {@code buyout} block when {@code buyoutDate} is set. {@code residualJson}, {@code listPriceJson} and {@code monthlyPaymentJson}
     * are raw JSON literals (a quoted decimal string); null drops the field. Start 2027-01-01.
     */
    static String contractBuyout(UUID id, String status, UUID customerId, List<Row> rows, String residualJson, String listPriceJson,
            String monthlyPaymentJson, String buyoutDate) {
        List<String> top = new ArrayList<>();
        top.add("\"id\":\"" + id + "\"");
        top.add("\"customerId\":\"" + customerId + "\",\"customerName\":\"" + BUYOUT_NAME + "\"");
        if (status != null) top.add("\"status\":\"" + status + "\"");
        top.add("\"startDate\":\"2027-01-01\",\"termMonths\":" + rows.size() + ",\"downPayment\":\"4800.00\"");
        if (residualJson != null) top.add("\"residualValue\":" + residualJson);
        if (monthlyPaymentJson != null) top.add("\"monthlyPayment\":" + monthlyPaymentJson);
        top.add("\"vehicle\":{\"id\":\"" + UUID.randomUUID() + "\",\"vin\":\"WVWZZZ1KZAW000001\""
                + (listPriceJson == null ? "" : ",\"listPrice\":" + listPriceJson) + "}");
        if (buyoutDate != null) {
            top.add("\"buyout\":{\"date\":\"" + buyoutDate + "\",\"requestedBy\":\"sales\",\"requestedAt\":\"" + buyoutDate
                    + "T09:00:00Z\"}");
        }
        top.add("\"version\":4");
        List<String> rs = new ArrayList<>();
        for (Row r : rows) rs.add(rowJson(r, false));
        top.add("\"schedule\":[" + String.join(",", rs) + "]");
        return "{" + String.join(",", top) + "}";
    }
}
