package lab.erp.contract.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import lab.erp.contract.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Design D6 migration test: V6 database with SIGNED and returned contracts, migrated to V7; named checks, shapes. */
class ContractBuyoutMigrationTest {

    static Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).load();
    }

    static UUID insert(JdbcTemplate jdbc, String status, String extraColumns, String extraValues) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into contract (id, application_id, customer_id, customer_name, vehicle_id, vin, make, model, "
                + "list_price, term_months, down_payment, residual_percent, residual_value, km_per_year, annual_rate, "
                + "monthly_payment, total_payments, total_interest, start_date, status, created_by, created_at, version"
                + extraColumns + ") values (?, ?, ?, 'Olena Koval', ?, 'WVWZZZ1KZAW000001', 'Volkswagen', 'Golf', "
                + "24000.00, 48, 4800.00, 30, 7200.00, 15000, 0.0499, 400.00, 19200.00, 1200.00, date '2027-01-01', ?, "
                + "'sales', now(), 3" + extraValues + ")",
                id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status);
        return id;
    }

    static void assertRejected(JdbcTemplate jdbc, String check, String sql, Object... args) {
        assertThatThrownBy(() -> jdbc.update(sql, args)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(check);
    }

    @Test
    void v6RowsSurviveV7AndTheChecksAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V8 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role contract_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "6").migrate();
            UUID signed = insert(jdbc, "SIGNED", "", "");
            UUID returned = insert(jdbc, "CLOSED", ", return_id, returned_at, closed_at, final_invoice_id",
                    ", gen_random_uuid(), now(), now(), gen_random_uuid()");

            flyway(ds, "latest").migrate();

            assertThat(jdbc.queryForObject("select status from contract where id = ?", String.class, signed))
                    .isEqualTo("SIGNED");
            assertThat(jdbc.queryForObject("select version from contract where id = ?", Long.class, signed)).isEqualTo(3L);
            assertThat(jdbc.queryForObject("select buyout_date from contract where id = ?", java.sql.Date.class, signed))
                    .isNull();
            assertThat(jdbc.queryForObject("select buyout_requested_by is null and buyout_requested_at is null "
                    + "from contract where id = ?", Boolean.class, returned)).isTrue();
            assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid = 'contract'::regclass "
                    + "and contype = 'c'", String.class))
                    .contains("contract_status_check", "contract_buyout_shape_check");

            // accepted: the new status with a full block, a bought-out CLOSED, and back to SIGNED
            jdbc.update("update contract set status = 'BUYING_OUT', buyout_date = date '2030-12-01', "
                    + "buyout_requested_by = 'sales', buyout_requested_at = now() where id = ?", signed);
            jdbc.update("update contract set status = 'CLOSED', closed_at = now(), final_invoice_id = gen_random_uuid() "
                    + "where id = ?", signed);
            UUID buying = insert(jdbc, "BUYING_OUT", ", buyout_date, buyout_requested_by, buyout_requested_at",
                    ", date '2030-12-01', 'sales', now()");
            jdbc.update("update contract set status = 'SIGNED', buyout_date = null, buyout_requested_by = null, "
                    + "buyout_requested_at = null where id = ?", buying);

            // rejected shapes
            assertRejected(jdbc, "contract_status_check", "update contract set status = 'BOUGHT_OUT' where id = ?", buying);
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set status = 'BUYING_OUT' where id = ?",
                    buying); // BUYING_OUT without a block
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_date = date '2030-12-01', "
                    + "buyout_requested_by = 'sales', buyout_requested_at = now() where id = ?", buying); // block on SIGNED
            UUID b2 = insert(jdbc, "BUYING_OUT", ", buyout_date, buyout_requested_by, buyout_requested_at",
                    ", date '2030-12-01', 'sales', now()");
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_requested_by = null where id = ?", b2);
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_requested_at = null where id = ?", b2);
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_date = null where id = ?", b2);
            assertRejected(jdbc, "contract_buyout_shape_check",
                    "update contract set status = 'CLOSED', return_id = gen_random_uuid() where id = ?", b2); // block + return_id
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set status = 'RETURNING' where id = ?", b2);
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set status = 'CANCELLED' where id = ?", b2);
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_date = date '2030-12-01', "
                    + "buyout_requested_by = 'sales', buyout_requested_at = now() where id = ?", returned); // return + block
            assertRejected(jdbc, "contract_buyout_shape_check", "update contract set buyout_date = date '2030-12-01', "
                    + "buyout_requested_by = 'sales', buyout_requested_at = now() where id = ?",
                    insert(jdbc, "DRAFT", "", "")); // block on a draft
        }
    }
}
