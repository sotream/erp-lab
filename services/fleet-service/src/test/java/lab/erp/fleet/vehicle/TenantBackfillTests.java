package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;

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

/** Spec tenant-data-core "Backfill": rows from before V9 belong to tenant acme. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, MutableClock.Config.class,
        TenantBackfillTests.PreV9Data.class})
class TenantBackfillTests {

    static final UUID VEHICLE = UUID.fromString("d1111111-1111-4111-8111-111111111111");
    static final UUID RETURN = UUID.fromString("d2222222-2222-4222-8222-222222222222");

    @TestConfiguration(proxyBeanMethods = false)
    static class PreV9Data {
        @Bean
        FlywayMigrationStrategy migrateToV8ThenSeedThenLatest() {
            return flyway -> {
                Flyway.configure().configuration(flyway.getConfiguration()).target("8").load().migrate();
                JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version,"
                        + " created_at) values (?, 'MIG90000000000001', 'Audi', 'A3', 2023, 30000.00, 4200, 'IN_STOCK',"
                        + " 3, now())", VEHICLE);
                jdbc.update("insert into vehicle_return (id, vehicle_id, contract_id, return_date, start_km, odometer_km,"
                        + " damages_total, status, recorded_by, recorded_at) values (?, ?, ?, date '2026-01-01', 0, 10,"
                        + " 5.00, 'RECORDED', 'fleet', now())", RETURN, VEHICLE, UUID.randomUUID());
                jdbc.update("insert into vehicle_return_damage (return_id, position, description, amount)"
                        + " values (?, 1, 'scratch', 5.00)", RETURN);
                flyway.migrate();
            };
        }
    }

    // fixture mode: this session reads as tenant acme, so a row of another tenant would not show up here
    @Autowired JdbcTemplate jdbc;

    @Test
    void oldRowsBelongToAcme() {
        for (String table : new String[] {"vehicle", "vehicle_return", "vehicle_return_damage"}) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where tenant_id = 'acme'", Integer.class))
                    .as(table).isEqualTo(1);
        }
    }
}
