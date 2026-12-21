package lab.erp.contract.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import lab.erp.contract.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Design D7 migration test: V5 database with a SIGNED contract, migrated to V6; named checks and rejected rows. */
class ContractSwapMigrationTest {

    static Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).load();
    }

    @Test
    void v5RowsSurviveV6AndTheChecksAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V8 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role contract_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "5").migrate();
            UUID contract = UUID.randomUUID(), vehicle = UUID.randomUUID();
            jdbc.update("insert into contract (id, application_id, customer_id, customer_name, vehicle_id, vin, make, model, "
                    + "list_price, term_months, down_payment, residual_percent, residual_value, km_per_year, annual_rate, "
                    + "monthly_payment, total_payments, total_interest, start_date, status, created_by, created_at, version) "
                    + "values (?, ?, ?, 'Olena Koval', ?, 'WVWZZZ1KZAW000001', 'Volkswagen', 'Golf', 24000.00, 48, 4800.00, "
                    + "30, 7200.00, 15000, 0.0499, 400.00, 19200.00, 1200.00, date '2027-01-01', 'SIGNED', 'sales', now(), 3)",
                    contract, UUID.randomUUID(), UUID.randomUUID(), vehicle);

            flyway(ds, "latest").migrate();

            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables "
                    + "where table_name = 'contract_vehicle_swap'", Integer.class)).as("table contract_vehicle_swap").isEqualTo(1);
            assertThat(jdbc.queryForObject("select vehicle_id from contract where id = ?", UUID.class, contract))
                    .isEqualTo(vehicle);
            assertThat(jdbc.queryForObject("select version from contract where id = ?", Long.class, contract)).isEqualTo(3L);
            assertThat(jdbc.queryForObject("select count(*) from contract_vehicle_swap", Integer.class)).isZero();
            assertThat(jdbc.queryForList("select conname from pg_constraint "
                    + "where conrelid = 'contract_vehicle_swap'::regclass and contype = 'c'", String.class))
                    .contains("contract_vehicle_swap_km_check", "contract_vehicle_swap_vehicles_check");
            assertThat(jdbc.queryForList("select indexname from pg_indexes where tablename = 'contract_vehicle_swap'",
                    String.class)).contains("contract_vehicle_swap_contract_idx");

            // accepted: the km limits themselves
            UUID kept = UUID.randomUUID();
            insert(jdbc, kept, contract, 0, 2000000, UUID.randomUUID(), UUID.randomUUID());
            insert(jdbc, UUID.randomUUID(), contract, 2000000, 0, UUID.randomUUID(), UUID.randomUUID());

            // rejected rows
            assertThat(List.of(-1, 2000001)).allSatisfy(km -> {
                assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), contract, km, 0, UUID.randomUUID(), UUID.randomUUID()))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("contract_vehicle_swap_km_check");
                assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), contract, 0, km, UUID.randomUUID(), UUID.randomUUID()))
                        .isInstanceOf(DataIntegrityViolationException.class)
                        .hasMessageContaining("contract_vehicle_swap_km_check");
            });
            UUID same = UUID.randomUUID();
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), contract, 1, 1, same, same))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("contract_vehicle_swap_vehicles_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), 1, 1, UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(DataIntegrityViolationException.class); // no such contract
            assertThatThrownBy(() -> insert(jdbc, kept, contract, 1, 1, UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(DataIntegrityViolationException.class); // swap_id is the key
        }
    }

    static void insert(JdbcTemplate jdbc, UUID swapId, UUID contract, int odometerKm, int newStartKm, UUID oldVehicle,
            UUID newVehicle) {
        jdbc.update("insert into contract_vehicle_swap (swap_id, contract_id, old_vehicle_id, old_vin, new_vehicle_id, "
                + "new_vin, swap_date, odometer_km, new_start_km, swapped_at) values (?, ?, ?, 'WVWZZZ1KZAW000001', ?, "
                + "'WVWZZZ1JZXW000123', date '2027-05-10', ?, ?, now())", swapId, contract, oldVehicle, newVehicle,
                odometerKm, newStartKm);
    }
}
