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
 * Design D7: V8 adds the sale columns and the named check {@code vehicle_sale_shape_check}. The context starts on a V7
 * database holding a leased, an in-stock and a sold car, then migrates. Runs on the Postgres image of
 * {@link TestcontainersConfiguration}.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class,
        VehicleSaleMigrationTests.PreV8Data.class})
class VehicleSaleMigrationTests {

    static final UUID LEASED = UUID.fromString("c1111111-1111-4111-8111-111111111111");
    static final UUID IN_STOCK = UUID.fromString("c2222222-2222-4222-8222-222222222222");
    static final UUID SOLD = UUID.fromString("c3333333-3333-4333-8333-333333333333");
    static final UUID HOLDER = UUID.fromString("c4444444-4444-4444-8444-444444444444");
    static final UUID CONTRACT = UUID.fromString("c5555555-5555-4555-8555-555555555555");

    @TestConfiguration(proxyBeanMethods = false)
    static class PreV8Data {
        @Bean
        FlywayMigrationStrategy migrateToV7ThenSeedThenLatest() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("7").load().migrate();
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at, contract_id, lease_start_date, lease_start_km, lease_prior_km, lease_list_price)"
                        + " values (?, 'MIG80000000000001', 'Audi', 'A3', 2023, 30000.00, 4200, 'LEASED', 3, now(), ?,"
                        + " date '2027-01-01', 100, 0, 30000.00)", LEASED, HOLDER);
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at) values (?, 'MIG80000000000002', 'Audi', 'A4', 2023, 32000.00, 100, 'IN_STOCK',"
                        + " 0, now())", IN_STOCK);
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at) values (?, 'MIG80000000000003', 'Audi', 'A5', 2023, 35000.00, 9000, 'SOLD',"
                        + " 2, now())", SOLD);
                flyway.migrate();
            };
        }
    }

    @Autowired JdbcTemplate jdbc;

    void rejects(String constraint, String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).as(constraint).hasMessageContaining(constraint);
    }

    @Test
    void runsOnThePinnedPostgresImage() {
        String major = TestcontainersConfiguration.POSTGRES_IMAGE.split(":")[1].split("[.-]")[0];
        assertThat(jdbc.queryForObject("select current_setting('server_version_num')::int / 10000", Integer.class))
                .isEqualTo(Integer.parseInt(major));
    }

    @Test
    void namedCheckExists() {
        List<String> names = jdbc.queryForList("select conname from pg_constraint where contype = 'c'", String.class);
        assertThat(names).contains("vehicle_sale_shape_check");
    }

    @Test
    void existingVehiclesKeepTheirShapeAndHaveNoSale() {
        assertThat(jdbc.queryForObject("select count(*) from vehicle where id in (?, ?, ?)"
                + " and sold_contract_id is null and sold_on is null", Integer.class, LEASED, IN_STOCK, SOLD))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("select status from vehicle where id = ?", String.class, SOLD)).isEqualTo("SOLD");
        assertThat(jdbc.queryForObject("select version from vehicle where id = ?", Integer.class, LEASED)).isEqualTo(3);
    }

    @Test
    void rejectedSaleShapes() {
        rejects("vehicle_sale_shape_check",
                "update vehicle set sold_contract_id = ? where id = ?", CONTRACT, SOLD);
        rejects("vehicle_sale_shape_check",
                "update vehicle set sold_on = date '2030-12-10' where id = ?", SOLD);
        rejects("vehicle_sale_shape_check",
                "update vehicle set sold_contract_id = ?, sold_on = date '2030-12-10' where id = ?", CONTRACT, IN_STOCK);
        rejects("vehicle_sale_shape_check",
                "update vehicle set sold_contract_id = ?, sold_on = date '2030-12-10' where id = ?", CONTRACT, LEASED);
    }

    @Test
    void acceptedSaleShapeAndItsLimit() {
        jdbc.update("update vehicle set sold_contract_id = ?, sold_on = date '2030-12-10' where id = ?", CONTRACT, SOLD);
        assertThat(jdbc.queryForObject("select sold_on::text from vehicle where id = ?", String.class, SOLD))
                .isEqualTo("2030-12-10");
        // a sold car cannot leave SOLD while it keeps its sale
        rejects("vehicle_sale_shape_check", "update vehicle set status = 'IN_STOCK' where id = ?", SOLD);
        jdbc.update("update vehicle set sold_contract_id = null, sold_on = null where id = ?", SOLD);
    }
}
