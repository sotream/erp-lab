package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, VehicleApiTests.FixedClockConfig.class})
class VehicleApiTests {

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneOffset.UTC);
        }
    }

    record Resp(int status, String contentType, String location, JsonNode body) {}

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String VIN1 = "WVWZZZ1KZAW000001";

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    RestClient http;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from vehicle");
        http = RestClient.create("http://localhost:" + port);
    }

    // ---- helpers ----

    /** Default caller: a fleet manager. */
    Resp call(String method, String path, String json) {
        return call(method, path, json, TestJwt.token("fleet", "fleet-manager"));
    }

    Resp call(String method, String path, String json, String token) {
        var spec = http.method(org.springframework.http.HttpMethod.valueOf(method)).uri(path);
        if (token != null) spec.header("Authorization", "Bearer " + token);
        if (json != null) spec.contentType(MediaType.APPLICATION_JSON).body(json);
        return spec.exchange((req, res) -> {
            String text = new String(res.getBody().readAllBytes());
            JsonNode node = text.isBlank() ? null : JSON.readTree(text);
            var ct = res.getHeaders().getContentType();
            var loc = res.getHeaders().getFirst("Location");
            return new Resp(res.getStatusCode().value(), ct == null ? "" : ct.toString(), loc, node);
        });
    }

    Resp post(String path, String json) { return call("POST", path, json); }
    Resp get(String path) { return call("GET", path, null); }

    static String reg(String vin, int year, String price, int mileage) {
        return "{\"vin\":\"%s\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":%d,\"listPrice\":%s,\"mileageKm\":%d}"
                .formatted(vin, year, price, mileage);
    }

    String register(String vin) {
        Resp r = post("/api/fleet/vehicles", reg(vin, 2024, "\"28990.00\"", 12));
        assertThat(r.status()).isEqualTo(201);
        return r.body().get("id").asString();
    }

    String vin(int n) { return "WVWZZZ1KZAW%06d".formatted(n); }

    Resp status(String id, String status, long version) {
        return post("/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"%s\",\"version\":%d}".formatted(status, version));
    }

    Resp mileage(String id, int km, long version) {
        return post("/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":%d,\"version\":%d}".formatted(km, version));
    }

    void setRow(String id, String col, Object val) {
        jdbc.update("update vehicle set " + col + " = ? where id = ?", val, java.util.UUID.fromString(id));
    }

    Set<String> errorFields(Resp r) {
        Set<String> f = new HashSet<>();
        JsonNode errs = r.body() == null ? null : r.body().get("errors");
        if (errs != null) errs.forEach(e -> f.add(e.get("field").asString()));
        return f;
    }

    void assertProblem(Resp r, int status) {
        assertThat(r.status()).isEqualTo(status);
        assertThat(r.contentType()).startsWith("application/problem+json");
    }

    Resp fetch(String id) { return get("/api/fleet/vehicles/" + id); }

    // ---- Register a vehicle ----

    @Test
    void validRegistration() {
        Resp r = post("/api/fleet/vehicles",
                "{\"vin\":\"WVWZZZ1KZAW000001\",\"make\":\"Volkswagen\",\"model\":\"Golf\",\"year\":2024,\"listPrice\":\"28990.00\",\"mileageKm\":12}");
        assertThat(r.status()).isEqualTo(201);
        String id = r.body().get("id").asString();
        assertThat(r.location()).endsWith("/api/fleet/vehicles/" + id);
        assertThat(r.body().get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(r.body().get("version").asLong()).isZero();
        assertThat(r.body().get("listPrice").isString()).isTrue();
        assertThat(r.body().get("listPrice").asString()).isEqualTo("28990.00");
    }

    @Test
    void vinIsNormalised() {
        Resp r = post("/api/fleet/vehicles", reg("wvwzzz1kzaw000002 ", 2024, "\"28990.00\"", 12));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("vin").asString()).isEqualTo("WVWZZZ1KZAW000002");
        assertThat(fetch(r.body().get("id").asString()).body().get("vin").asString()).isEqualTo("WVWZZZ1KZAW000002");
    }

    // ---- Registration input is validated ----

    @Test
    void priceAsAJsonNumber() {
        Resp r = post("/api/fleet/vehicles", reg(VIN1, 2024, "28990", 12));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("listPrice").isString()).isTrue();
        assertThat(r.body().get("listPrice").asString()).isEqualTo("28990.00");
    }

    @Test
    void vinWithAForbiddenLetter() {
        Resp r = post("/api/fleet/vehicles", reg("WVWZZZ1KZAW00000O", 2024, "\"28990.00\"", 12));
        assertProblem(r, 400);
        assertThat(errorFields(r)).contains("vin");
    }

    @Test
    void severalInvalidFields() {
        Resp r = post("/api/fleet/vehicles", reg("WVWZZZ1KZAW00001", 1989, "\"0\"", 12));
        assertProblem(r, 400);
        assertThat(errorFields(r)).contains("vin", "year", "listPrice");
    }

    @Test
    void priceWithThreeDecimals() {
        Resp r = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.001\"", 12));
        assertProblem(r, 400);
        assertThat(errorFields(r)).contains("listPrice");
    }

    @Test
    void yearBoundaries() {
        assertThat(post("/api/fleet/vehicles", reg(vin(1), 1990, "\"1000.00\"", 0)).status()).isEqualTo(201);
        assertThat(post("/api/fleet/vehicles", reg(vin(2), 2027, "\"1000.00\"", 0)).status()).isEqualTo(201);
        Resp r = post("/api/fleet/vehicles", reg(vin(3), 2028, "\"1000.00\"", 0));
        assertProblem(r, 400);
        assertThat(errorFields(r)).contains("year");
    }

    @Test
    void outOfRangeNumbers() {
        Resp km = post("/api/fleet/vehicles", reg(vin(1), 2024, "\"1000.00\"", 2000001));
        assertProblem(km, 400);
        assertThat(errorFields(km)).contains("mileageKm");
        Resp price = post("/api/fleet/vehicles", reg(vin(2), 2024, "\"10000000.01\"", 0));
        assertProblem(price, 400);
        assertThat(errorFields(price)).contains("listPrice");
    }

    @Test
    void registrationWithNonIntegerMileage() {
        Resp r = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 0)
                .replace("\"mileageKm\":0", "\"mileageKm\":12.5"));
        assertProblem(r, 400);
        Set<String> f = errorFields(r);
        if (!f.isEmpty()) assertThat(f).contains("mileageKm");
        assertThat(jdbc.queryForObject("select count(*) from vehicle", Integer.class)).isZero();
    }

    @Test
    void registrationWithNonIntegerYear() {
        Resp r = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12)
                .replace("\"year\":2024", "\"year\":2024.5"));
        assertProblem(r, 400);
        Set<String> f = errorFields(r);
        if (!f.isEmpty()) assertThat(f).contains("year");
        assertThat(jdbc.queryForObject("select count(*) from vehicle", Integer.class)).isZero();
    }

    @Test
    void mileageCommandWithNonIntegerReading() {
        String id = register(VIN1);
        setRow(id, "mileage_km", 1500);
        Resp r = post("/api/fleet/vehicles/" + id + "/mileage", "{\"mileageKm\":1500.5,\"version\":0}");
        assertThat(r.status()).isEqualTo(400);
        Resp v = fetch(id);
        assertThat(v.body().get("mileageKm").asInt()).isEqualTo(1500);
        assertThat(v.body().get("version").asLong()).isZero();
    }

    @Test
    void statusCommandWithNonIntegerVersion() {
        String id = register(VIN1);
        Resp r = post("/api/fleet/vehicles/" + id + "/status", "{\"status\":\"IN_SERVICE\",\"version\":0.5}");
        assertThat(r.status()).isEqualTo(400);
        Resp v = fetch(id);
        assertThat(v.body().get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(v.body().get("version").asLong()).isZero();
    }

    // ---- A VIN is registered once ----

    @Test
    void duplicateVin() {
        register(VIN1);
        Resp r = post("/api/fleet/vehicles", reg("wvwzzz1kzaw000001", 2024, "\"28990.00\"", 12));
        assertProblem(r, 409);
        assertThat(r.body().toString()).contains(VIN1);
        assertThat(jdbc.queryForObject("select count(*) from vehicle where vin = ?", Integer.class, VIN1)).isEqualTo(1);
    }

    @Test
    void concurrentDuplicateRegistrations() throws Exception {
        var latch = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> fs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fs.add(pool.submit(() -> {
                    latch.await();
                    return post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12)).status();
                }));
            }
            latch.countDown();
            Set<Integer> statuses = new HashSet<>();
            for (var f : fs) statuses.add(f.get());
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(jdbc.queryForObject("select count(*) from vehicle", Integer.class)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- Look up a vehicle ----

    @Test
    void existingVehicle() {
        Resp created = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12));
        String id = created.body().get("id").asString();
        Resp r = fetch(id);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body()).isEqualTo(created.body());
    }

    @Test
    void unknownId() {
        assertProblem(get("/api/fleet/vehicles/00000000-0000-0000-0000-000000000000"), 404);
        assertProblem(get("/api/fleet/vehicles/abc"), 404);
    }

    @Test
    void unknownVehicleDoesNotEchoTheId() {
        String other = "00000000-0000-0000-0000-000000001234";
        String ret = "{\"version\":0,\"odometerKm\":500,\"damages\":[]}";
        String swp = "{\"version\":0,\"replacementVehicleId\":\"" + other
                + "\",\"odometerKm\":500,\"damages\":[]}";
        for (String[] c : new String[][] {{"00000000-0000-0000-0000-00000000abcd", "abcd"},
                {"not-a-uuid-4711", "4711"}}) {
            String base = "/api/fleet/vehicles/" + c[0];
            Map<String, Resp> answers = new LinkedHashMap<>();
            answers.put("get", get(base));
            answers.put("status", status(c[0], "IN_SERVICE", 0));
            answers.put("mileage", mileage(c[0], 1500, 0));
            answers.put("return", post(base + "/return", ret));
            answers.put("swap", post(base + "/swap", swp));
            answers.forEach((name, r) -> {
                String what = c[0] + " " + name;
                assertProblem(r, 404);
                assertThat(r.body().get("detail").asString()).as(what).isEqualTo("Vehicle not found");
                assertThat(String.valueOf(r.body())).as(what).doesNotContain(c[1]);
            });
        }
    }

    @Test
    void unknownVehicleInstanceDoesNotEchoTheId() {
        for (String id : new String[] {"00000000-0000-0000-0000-00000000abcd", "not-a-uuid-4711"}) {
            Resp r = get("/api/fleet/vehicles/" + id);
            assertProblem(r, 404);
            JsonNode instance = r.body().get("instance");
            assertThat(instance == null ? "" : instance.asString()).as(id).doesNotContain("abcd").doesNotContain("4711");
        }
    }

    // ---- List vehicles ----

    @Test
    void filterByStatus() {
        register(vin(1));
        String svc = register(vin(2));
        register(vin(3));
        assertThat(status(svc, "IN_SERVICE", 0).status()).isEqualTo(200);
        Resp r = get("/api/fleet/vehicles?status=IN_SERVICE");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("items")).hasSize(1);
        assertThat(r.body().get("items").get(0).get("id").asString()).isEqualTo(svc);
        assertThat(r.body().get("total").asInt()).isEqualTo(1);
    }

    @Test
    void paging() {
        for (int i = 1; i <= 25; i++) {
            register(vin(i));
            // the test clock is fixed, so spread registration times to make "oldest" well defined
            jdbc.update("update vehicle set created_at = ? where vin = ?",
                    java.sql.Timestamp.from(Instant.parse("2026-06-01T00:00:00Z").plusSeconds(i)), vin(i));
        }
        Resp r = get("/api/fleet/vehicles?page=1&size=20");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("items")).hasSize(5);
        assertThat(r.body().get("total").asInt()).isEqualTo(25);
        assertThat(r.body().get("page").asInt()).isEqualTo(1);
        assertThat(r.body().get("size").asInt()).isEqualTo(20);
        List<String> vins = new ArrayList<>();
        r.body().get("items").forEach(n -> vins.add(n.get("vin").asString()));
        assertThat(vins).containsExactly(vin(5), vin(4), vin(3), vin(2), vin(1));
    }

    @Test
    void emptyRegister() {
        Resp r = get("/api/fleet/vehicles");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("items")).isEmpty();
        assertThat(r.body().get("total").asInt()).isZero();
    }

    @Test
    void invalidQuery() {
        assertThat(get("/api/fleet/vehicles?status=PARKED").status()).isEqualTo(400);
        assertThat(get("/api/fleet/vehicles?size=500").status()).isEqualTo(400);
    }

    // ---- List vehicles by price ----

    void registerPriced(int n, String price) {
        assertThat(post("/api/fleet/vehicles", reg(vin(n), 2024, "\"" + price + "\"", 12)).status()).isEqualTo(201);
    }

    List<String> prices(Resp r) {
        List<String> out = new java.util.ArrayList<>();
        r.body().get("items").forEach(i -> out.add(i.get("listPrice").asString()));
        java.util.Collections.sort(out);
        return out;
    }

    @Test
    void inStockWithinABand() {
        registerPriced(1, "21600.00");
        registerPriced(2, "26400.00");
        registerPriced(3, "21599.99");
        registerPriced(4, "26400.01");

        Resp r = get("/api/fleet/vehicles?status=IN_STOCK&minListPrice=21600.00&maxListPrice=26400.00");

        assertThat(r.status()).isEqualTo(200);
        assertThat(prices(r)).containsExactly("21600.00", "26400.00");
        assertThat(r.body().get("total").asLong()).isEqualTo(2);
    }

    @Test
    void onlyOnePriceBound() {
        registerPriced(1, "21600.00");
        registerPriced(2, "21600.01");
        registerPriced(3, "100.00");

        Resp max = get("/api/fleet/vehicles?maxListPrice=21600.00");
        Resp min = get("/api/fleet/vehicles?minListPrice=21600.01");

        assertThat(prices(max)).containsExactly("100.00", "21600.00");
        assertThat(prices(min)).containsExactly("21600.01");
    }

    @Test
    void priceFilterTogetherWithTheStatusFilter() {
        registerPriced(1, "21600.00");
        String sold = register(vin(2));
        setRow(sold, "list_price", new java.math.BigDecimal("21600.00"));
        assertThat(status(sold, "SOLD", 0).status()).isEqualTo(200);

        Resp r = get("/api/fleet/vehicles?status=IN_STOCK&minListPrice=21600.00&maxListPrice=21600.00");

        assertThat(r.body().get("total").asLong()).isEqualTo(1);
    }

    @Test
    void invalidPriceFilter() {
        registerPriced(1, "21600.00");
        for (String q : List.of("minListPrice=abc", "minListPrice=-1", "maxListPrice=1e3", "minListPrice=10.005",
                "minListPrice=200&maxListPrice=100")) {
            assertThat(get("/api/fleet/vehicles?" + q).status()).as(q).isEqualTo(400);
        }
    }

    // ---- Command requests are checked in a fixed order ----

    @Test
    void unknownStatusValue() {
        String id = register(VIN1);
        assertThat(status(id, "PARKED", 0).status()).isEqualTo(400);
        assertThat(post("/api/fleet/vehicles/" + id + "/status", "{\"status\":\"IN_SERVICE\"}").status()).isEqualTo(400);
        Resp v = fetch(id);
        assertThat(v.body().get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(v.body().get("version").asLong()).isZero();
    }

    @Test
    void staleAndInvalidAtOnce() {
        String id = register(VIN1);
        setRow(id, "mileage_km", 1500);
        setRow(id, "version", 1L);
        assertThat(mileage(id, 100, 0).status()).isEqualTo(409);
    }

    // ---- Status changes follow the lifecycle ----

    @Test
    void sendToServiceAndBack() {
        String id = register(VIN1);
        Resp a = status(id, "IN_SERVICE", 0);
        assertThat(a.status()).isEqualTo(200);
        assertThat(a.body().get("version").asLong()).isEqualTo(1);
        Resp b = status(id, "IN_STOCK", 1);
        assertThat(b.status()).isEqualTo(200);
        Resp v = fetch(id);
        assertThat(v.body().get("status").asString()).isEqualTo("IN_STOCK");
        assertThat(v.body().get("version").asLong()).isEqualTo(2);
    }

    @Test
    void soldIsFinal() {
        String id = register(VIN1);
        assertThat(status(id, "SOLD", 0).status()).isEqualTo(200);
        Resp r = status(id, "IN_STOCK", 1);
        assertProblem(r, 409);
        assertThat(r.body().toString()).contains("SOLD", "IN_STOCK");
        assertThat(fetch(id).body().get("status").asString()).isEqualTo("SOLD");
    }

    @Test
    void leasedIsReservedForContracts() {
        String id = register(VIN1);
        Resp r = status(id, "LEASED", 0);
        assertProblem(r, 409);
        assertThat(r.body().toString()).contains("IN_STOCK", "LEASED");
        assertThat(fetch(id).body().get("status").asString()).isEqualTo("IN_STOCK");
    }

    @Test
    void sellingAVehicleInService() {
        String id = register(VIN1);
        assertThat(status(id, "IN_SERVICE", 0).status()).isEqualTo(200);
        assertProblem(status(id, "SOLD", 1), 409);
        assertThat(fetch(id).body().get("status").asString()).isEqualTo("IN_SERVICE");
    }

    // ---- Mileage only grows ----

    @Test
    void higherReading() {
        String id = register(VIN1);
        Resp r = mileage(id, 1500, 0);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("mileageKm").asInt()).isEqualTo(1500);
        assertThat(r.body().get("version").asLong()).isEqualTo(1);
    }

    @Test
    void sameReading() {
        String id = register(VIN1);
        setRow(id, "mileage_km", 1500);
        setRow(id, "version", 4L);
        Resp r = mileage(id, 1500, 4);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("mileageKm").asInt()).isEqualTo(1500);
        assertThat(r.body().get("version").asLong()).isEqualTo(4);
        assertThat(fetch(id).body().get("version").asLong()).isEqualTo(4);
    }

    @Test
    void lowerReading() {
        String id = register(VIN1);
        setRow(id, "mileage_km", 1500);
        Resp r = mileage(id, 1499, 0);
        assertProblem(r, 422);
        assertThat(r.body().toString()).contains("1499", "1500");
        assertThat(fetch(id).body().get("mileageKm").asInt()).isEqualTo(1500);
    }

    @Test
    void anyReadingOnASoldVehicle() {
        String id = register(VIN1);
        setRow(id, "mileage_km", 1500);
        setRow(id, "status", "SOLD");
        assertThat(mileage(id, 1500, 0).status()).isEqualTo(409);
        assertThat(mileage(id, 1600, 0).status()).isEqualTo(409);
        Resp v = fetch(id);
        assertThat(v.body().get("mileageKm").asInt()).isEqualTo(1500);
        assertThat(v.body().get("version").asLong()).isZero();
    }

    // ---- Stale writes are rejected ----

    @Test
    void twoUsersEditTheSameVehicle() {
        String id = register(VIN1);
        setRow(id, "version", 3L);
        assertThat(status(id, "IN_SERVICE", 3).status()).isEqualTo(200);
        assertThat(mileage(id, 5000, 3).status()).isEqualTo(409);
        Resp v = fetch(id);
        assertThat(v.body().get("status").asString()).isEqualTo("IN_SERVICE");
        assertThat(v.body().get("mileageKm").asInt()).isEqualTo(12);
        assertThat(v.body().get("version").asLong()).isEqualTo(4);
    }

    // ---- Money and data are stored exactly ----

    @Test
    void priceRoundTrip() {
        Resp r = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"19999.9\"", 12));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("listPrice").asString()).isEqualTo("19999.90");
        assertThat(fetch(r.body().get("id").asString()).body().get("listPrice").asString()).isEqualTo("19999.90");
    }

    @Test
    void restart() {
        // A true process restart is covered by the infra test later; here persistence is checked
        // by reading the row straight from the database and through a fresh HTTP GET.
        Resp created = post("/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12));
        String id = created.body().get("id").asString();
        assertThat(jdbc.queryForObject("select list_price::text from vehicle where id = ?", String.class,
                java.util.UUID.fromString(id))).isEqualTo("28990.00");
        assertThat(fetch(id).body()).isEqualTo(created.body());
    }

    // ---- Fleet access by role (fleet-vehicles) ----

    @Test
    void salesReadsCannotWrite() {
        String sales = TestJwt.token("sales", "sales");
        assertThat(call("GET", "/api/fleet/vehicles", null, sales).status()).isEqualTo(200);
        Resp r = call("POST", "/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12), sales);
        assertProblem(r, 403);
        assertThat(jdbc.queryForObject("select count(*) from vehicle", Integer.class)).isZero();
    }

    @Test
    void fleetManagerWrites() {
        String id = register(VIN1);
        assertThat(status(id, "IN_SERVICE", 0).status()).isEqualTo(200);
    }

    @Test
    void adminWrites() {
        String id = register(VIN1);
        Resp r = call("POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":1500,\"version\":0}", TestJwt.token("admin", "admin"));
        assertThat(r.status()).isEqualTo(200);
    }

    @Test
    void forbiddenBeforeInvalid() {
        Resp r = call("POST", "/api/fleet/vehicles", reg("bad", 1989, "\"0\"", 12),
                TestJwt.token("accountant", "accountant"));
        assertProblem(r, 403);
    }

    @Test
    void nonWriterCannotChangeStatusOrMileage() {
        String id = register(VIN1);
        String sales = TestJwt.token("sales", "sales");
        assertProblem(call("POST", "/api/fleet/vehicles/" + id + "/status",
                "{\"status\":\"IN_SERVICE\",\"version\":0}", sales), 403);
        assertProblem(call("POST", "/api/fleet/vehicles/" + id + "/mileage",
                "{\"mileageKm\":1500,\"version\":0}", sales), 403);
        assertThat(fetch(id).body().get("status").asString()).isEqualTo("IN_STOCK");
    }

    @Test
    void tokenWithoutAnyErpLabRoleCannotRead() {
        Resp r = call("GET", "/api/fleet/vehicles", null, TestJwt.token("nobody", "offline_access"));
        assertProblem(r, 403);
    }

    // ---- Services enforce permissions (role-access) ----

    @Test
    void directCallWithoutAToken() {
        Resp r = call("GET", "/api/fleet/vehicles", null, null);
        assertThat(r.status()).isEqualTo(401);
        assertThat(call("POST", "/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12), null).status())
                .isEqualTo(401);
    }

    @Test
    void tokenFromAnotherIssuerKey() {
        assertThat(call("GET", "/api/fleet/vehicles", null, TestJwt.wrongKey("fleet", "fleet-manager")).status())
                .isEqualTo(401);
    }

    @Test
    void wrongIssuer() {
        assertThat(call("GET", "/api/fleet/vehicles", null, TestJwt.wrongIssuer("fleet", "fleet-manager")).status())
                .isEqualTo(401);
    }

    @Test
    void expiredToken() {
        assertThat(call("GET", "/api/fleet/vehicles", null, TestJwt.expired("fleet", "fleet-manager")).status())
                .isEqualTo(401);
    }

    @Test
    void unauthorizedAndForbiddenAreProblemJson() {
        assertProblem(call("GET", "/api/fleet/vehicles", null, null), 401);
        assertProblem(call("POST", "/api/fleet/vehicles", reg(VIN1, 2024, "\"28990.00\"", 12),
                TestJwt.token("sales", "sales")), 403);
    }

    @Test
    void healthIsPublic() {
        assertThat(call("GET", "/actuator/health", null, null).status()).isEqualTo(200);
    }
}
