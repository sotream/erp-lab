package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Design D2: V7 adds the lease list price, backfills it and adds the named check. The context starts on a V6 database
 * holding leases in every shape the backfill handles, then migrates. Runs on the Postgres image of
 * {@link TestcontainersConfiguration}.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class,
        LeaseListPriceMigrationTests.PreV7Data.class})
class LeaseListPriceMigrationTests {

    static UUID id(int n) { return UUID.fromString("b%07d-0000-4000-8000-000000000000".formatted(n)); }

    // never swapped, 24000.00
    static final UUID NEVER = id(1);
    // swapped once: ONCE_OLD (24000.00) -> ONCE_NEW (25500.00)
    static final UUID ONCE_OLD = id(2), ONCE_NEW = id(3);
    // swapped twice: TWICE_1 (24000.00) -> TWICE_2 (26400.00) -> TWICE_3 (28000.00)
    static final UUID TWICE_1 = id(4), TWICE_2 = id(5), TWICE_3 = id(6);
    // swapped back: BACK_1 (24000.00) -> BACK_2 (26000.00) -> BACK_1
    static final UUID BACK_1 = id(7), BACK_2 = id(8);
    // never swapped with an open return, 24000.00
    static final UUID OPEN = id(9);
    static final UUID OPEN_RETURN = id(10);
    static final UUID IN_STOCK = id(11);
    static final UUID SOLD = id(12);

    @TestConfiguration(proxyBeanMethods = false)
    static class PreV7Data {
        static final String VEHICLE = "insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status,"
                + " version, created_at, contract_id, lease_start_date, lease_start_km, lease_prior_km)"
                + " values (?, ?, 'Audi', 'A3', 2023, ?::numeric, 100, ?, 1, now(), ?, ?::date, ?, ?)";
        static final String SWAP = "insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id, swap_date,"
                + " start_km, odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status, recorded_by,"
                + " recorded_at) values (?, ?, ?, ?, date '2027-05-10', 100, 200, 0, 100, 0, 'IN_STOCK', 'fleet',"
                + " ?::timestamptz)";

        static void leased(JdbcTemplate j, UUID id, String vin, String price, UUID contract) {
            j.update(VEHICLE, id, vin, price, "LEASED", contract, "2027-01-01", 100, 0);
        }

        static void idle(JdbcTemplate j, UUID id, String vin, String price, String status) {
            j.update(VEHICLE, id, vin, price, status, null, null, null, null);
        }

        @Bean
        FlywayMigrationStrategy migrateToV6ThenSeedThenLatest() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("6").load().migrate();
                JdbcTemplate j = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                UUID cNever = id(101), cOnce = id(102), cTwice = id(103), cBack = id(104), cOpen = id(105);

                leased(j, NEVER, "MIG70000000000001", "24000.00", cNever);

                idle(j, ONCE_OLD, "MIG70000000000002", "24000.00", "IN_STOCK");
                leased(j, ONCE_NEW, "MIG70000000000003", "25500.00", cOnce);
                j.update(SWAP, id(201), cOnce, ONCE_OLD, ONCE_NEW, "2027-05-10 10:00:00+00");

                idle(j, TWICE_1, "MIG70000000000004", "24000.00", "IN_STOCK");
                idle(j, TWICE_2, "MIG70000000000005", "26400.00", "IN_STOCK");
                leased(j, TWICE_3, "MIG70000000000006", "28000.00", cTwice);
                // ids run against the time order, so only recorded_at tells which swap came first
                j.update(SWAP, id(302), cTwice, TWICE_1, TWICE_2, "2027-05-10 10:00:00+00");
                j.update(SWAP, id(301), cTwice, TWICE_2, TWICE_3, "2027-05-11 10:00:00+00");

                leased(j, BACK_1, "MIG70000000000007", "24000.00", cBack);
                idle(j, BACK_2, "MIG70000000000008", "26000.00", "IN_STOCK");
                j.update(SWAP, id(402), cBack, BACK_1, BACK_2, "2027-05-10 10:00:00+00");
                j.update(SWAP, id(401), cBack, BACK_2, BACK_1, "2027-05-11 10:00:00+00");

                leased(j, OPEN, "MIG70000000000009", "24000.00", cOpen);
                j.update("insert into vehicle_return (id, vehicle_id, contract_id, return_date, start_km, odometer_km,"
                        + " damages_total, status, recorded_by, recorded_at, prior_km) values (?, ?, ?, date '2027-08-15',"
                        + " 100, 900, 0.00, 'RECORDED', 'fleet', now(), 0)", OPEN_RETURN, OPEN, cOpen);

                idle(j, IN_STOCK, "MIG70000000000010", "30000.00", "IN_STOCK");
                idle(j, SOLD, "MIG70000000000011", "31000.00", "SOLD");
                flyway.migrate();
            };
        }
    }

    @Autowired JdbcTemplate jdbc;

    BigDecimal price(UUID id) {
        return jdbc.queryForObject("select lease_list_price from vehicle where id = ?", BigDecimal.class, id);
    }

    void rejects(String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).as(sql).hasMessageContaining("vehicle_lease_list_price_check");
    }

    @Test
    void runsOnThePinnedPostgresImage() {
        String major = TestcontainersConfiguration.POSTGRES_IMAGE.split(":")[1].split("[.-]")[0];
        assertThat(jdbc.queryForObject("select current_setting('server_version_num')::int / 10000", Integer.class))
                .isEqualTo(Integer.parseInt(major));
    }

    @Test
    void existingLeaseIsBackfilled() {
        assertThat(price(NEVER)).isEqualByComparingTo("24000.00");
        assertThat(price(IN_STOCK)).isNull();
        assertThat(price(SOLD)).isNull();
        assertThat(price(ONCE_OLD)).isNull();
    }

    @Test
    void swappedLeaseIsBackfilledFromTheFirstCar() {
        assertThat(price(TWICE_3)).isEqualByComparingTo("24000.00");
        assertThat(price(TWICE_1)).isNull();
        assertThat(price(TWICE_2)).isNull();
    }

    @Test
    void swappedOnceIsBackfilledFromTheOldCar() {
        assertThat(price(ONCE_NEW)).isEqualByComparingTo("24000.00");
    }

    @Test
    void swappedBackToTheFirstCar() {
        assertThat(jdbc.queryForObject("select status from vehicle where id = ?", String.class, BACK_1))
                .isEqualTo("LEASED");
        assertThat(price(BACK_1)).isEqualByComparingTo("24000.00");
        assertThat(price(BACK_2)).isNull();
    }

    @Test
    void leaseWithAnOpenReturnIsBackfilled() {
        assertThat(price(OPEN)).isEqualByComparingTo("24000.00");
        var ret = jdbc.queryForMap("select status, start_km, odometer_km, prior_km, damages_total from vehicle_return"
                + " where id = ?", OPEN_RETURN);
        assertThat(ret.get("status")).isEqualTo("RECORDED");
        assertThat(ret.get("start_km")).isEqualTo(100);
        assertThat(ret.get("odometer_km")).isEqualTo(900);
        assertThat(ret.get("prior_km")).isEqualTo(0);
        assertThat((BigDecimal) ret.get("damages_total")).isEqualByComparingTo("0.00");
    }

    @Test
    void namedCheckExists() {
        List<String> names = jdbc.queryForList("select conname from pg_constraint where contype = 'c'", String.class);
        assertThat(names).contains("vehicle_lease_list_price_check");
    }

    @Test
    void databaseRefusesTheWrongShape() {
        rejects("update vehicle set lease_list_price = null where id = ?", NEVER);
        rejects("update vehicle set lease_list_price = 0.00 where id = ?", NEVER);
        rejects("update vehicle set lease_list_price = 24000.00 where id = ?", IN_STOCK);
    }
}
