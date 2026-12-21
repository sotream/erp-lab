package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * Design D4: V6 adds carried km, the swap tables and their named checks. The context starts on a V5 database holding a
 * lease and a recorded return, then migrates. Runs on the Postgres image of {@link TestcontainersConfiguration}.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class,
        VehicleSwapMigrationTests.PreV6Data.class})
class VehicleSwapMigrationTests {

    static final UUID LEASED = UUID.fromString("a1111111-1111-4111-8111-111111111111");
    static final UUID IN_STOCK = UUID.fromString("a2222222-2222-4222-8222-222222222222");
    static final UUID RETURNED = UUID.fromString("a3333333-3333-4333-8333-333333333333");
    static final UUID HOLDER = UUID.fromString("a4444444-4444-4444-8444-444444444444");
    static final UUID RETURNED_HOLDER = UUID.fromString("a5555555-5555-4555-8555-555555555555");
    static final UUID EXISTING_RETURN = UUID.fromString("a6666666-6666-4666-8666-666666666666");

    @TestConfiguration(proxyBeanMethods = false)
    static class PreV6Data {
        @Bean
        FlywayMigrationStrategy migrateToV5ThenSeedThenLatest() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("5").load().migrate();
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at, contract_id, lease_start_date, lease_start_km) values (?, 'MIG60000000000001',"
                        + " 'Audi', 'A3', 2023, 30000.00, 4200, 'LEASED', 3, now(), ?, date '2027-01-01', 100)",
                        LEASED, HOLDER);
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at) values (?, 'MIG60000000000002', 'Audi', 'A4', 2023, 32000.00, 100, 'IN_STOCK',"
                        + " 0, now())", IN_STOCK);
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at, contract_id, lease_start_date, lease_start_km) values (?, 'MIG60000000000003',"
                        + " 'Audi', 'A5', 2023, 35000.00, 9000, 'LEASED', 4, now(), ?, date '2027-01-01', 50)",
                        RETURNED, RETURNED_HOLDER);
                jdbc.update("insert into vehicle_return (id, vehicle_id, contract_id, return_date, start_km, odometer_km,"
                        + " damages_total, status, recorded_by, recorded_at) values (?, ?, ?, date '2027-08-15', 50, 9000,"
                        + " 10.00, 'RECORDED', 'fleet', now())", EXISTING_RETURN, RETURNED, RETURNED_HOLDER);
                jdbc.update("insert into vehicle_return_damage (return_id, position, description, amount)"
                        + " values (?, 0, 'Dent', 10.00)", EXISTING_RETURN);
                flyway.migrate();
            };
        }
    }

    @Autowired JdbcTemplate jdbc;

    void rejects(String constraint, String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).as(constraint).hasMessageContaining(constraint);
    }

    static final String SWAP_INSERT = "insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id,"
            + " swap_date, start_km, odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status,"
            + " recorded_by, recorded_at) values (?, ?, ?, ?, date '2027-05-10', ?, ?, ?, 300, ?, ?, 'fleet', now())";

    @Test
    void runsOnThePinnedPostgresImage() {
        String major = TestcontainersConfiguration.POSTGRES_IMAGE.split(":")[1].split("[.-]")[0];
        assertThat(jdbc.queryForObject("select current_setting('server_version_num')::int / 10000", Integer.class))
                .isEqualTo(Integer.parseInt(major));
    }

    @Test
    void leasedCarGetsPriorKmZero() {
        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?", Integer.class, LEASED))
                .isZero();
        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?", Integer.class, RETURNED))
                .isZero();
        assertThat(jdbc.queryForObject("select lease_prior_km from vehicle where id = ?", Integer.class, IN_STOCK))
                .isNull();
    }

    @Test
    void existingReturnsGetPriorKmZero() {
        assertThat(jdbc.queryForObject("select prior_km from vehicle_return where id = ?", Integer.class,
                EXISTING_RETURN)).isZero();
    }

    @Test
    void namedChecksExist() {
        List<String> names = jdbc.queryForList("select conname from pg_constraint where contype = 'c'", String.class);
        assertThat(names).contains("vehicle_lease_prior_km_check", "vehicle_return_prior_km_check",
                "vehicle_swap_km_check", "vehicle_swap_damages_total_check", "vehicle_swap_vehicles_check",
                "vehicle_swap_old_status_check", "vehicle_swap_damage_amount_check");
    }

    @Test
    void swapTablesExist() {
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_name in"
                + " ('vehicle_swap', 'vehicle_swap_damage')", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from pg_indexes where indexname = 'vehicle_swap_contract_idx'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectedVehicleShapes() {
        rejects("vehicle_lease_prior_km_check", "update vehicle set lease_prior_km = null where id = ?", LEASED);
        rejects("vehicle_lease_prior_km_check", "update vehicle set lease_prior_km = 0 where id = ?", IN_STOCK);
        rejects("vehicle_lease_prior_km_check", "update vehicle set lease_prior_km = -1 where id = ?", LEASED);
        rejects("vehicle_return_prior_km_check", "update vehicle_return set prior_km = -1 where id = ?",
                EXISTING_RETURN);
    }

    @Test
    void rejectedSwapShapes() {
        // lease km 2,000,001 = prior 1999000 + odometer 1301 - start 300
        rejects("vehicle_swap_km_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK, 300,
                1301, 1999000, new java.math.BigDecimal("0.00"), "IN_STOCK");
        rejects("vehicle_swap_km_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK, 300,
                299, 0, new java.math.BigDecimal("0.00"), "IN_STOCK");
        rejects("vehicle_swap_km_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK, 300,
                400, -1, new java.math.BigDecimal("0.00"), "IN_STOCK");
        rejects("vehicle_swap_damages_total_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK,
                0, 100, 0, new java.math.BigDecimal("-0.01"), "IN_SERVICE");
        rejects("vehicle_swap_damages_total_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK,
                0, 100, 0, new java.math.BigDecimal("200000.01"), "IN_SERVICE");
        rejects("vehicle_swap_vehicles_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, LEASED, 0,
                100, 0, new java.math.BigDecimal("0.00"), "IN_STOCK");
        rejects("vehicle_swap_old_status_check", SWAP_INSERT, UUID.randomUUID(), UUID.randomUUID(), LEASED, IN_STOCK,
                0, 100, 0, new java.math.BigDecimal("0.00"), "LEASED");
    }

    @Test
    void acceptedSwapAtTheLimitAndDamageAmountBounds() {
        UUID swap = UUID.randomUUID();
        // lease km exactly 2,000,000 = 1999000 + 1300 - 300
        jdbc.update(SWAP_INSERT, swap, UUID.randomUUID(), LEASED, IN_STOCK, 300, 1300, 1999000,
                new java.math.BigDecimal("20000.00"), "IN_SERVICE");
        jdbc.update("insert into vehicle_swap_damage (swap_id, position, description, amount) values (?, 0, 'Dent', 20000.00)",
                swap);
        rejects("vehicle_swap_damage_amount_check",
                "insert into vehicle_swap_damage (swap_id, position, description, amount) values (?, 1, 'x', 0)", swap);
        rejects("vehicle_swap_damage_amount_check",
                "insert into vehicle_swap_damage (swap_id, position, description, amount) values (?, 2, 'x', 20000.01)",
                swap);
        jdbc.update("delete from vehicle_swap_damage where swap_id = ?", swap);
        jdbc.update("delete from vehicle_swap where id = ?", swap);
    }
}
