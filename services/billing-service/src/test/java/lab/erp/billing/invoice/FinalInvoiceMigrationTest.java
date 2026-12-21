package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lab.erp.billing.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Design D7 migration test: V1 database with an installment, migrated to the latest version; named constraints and rejected
 * shapes. Since V9 (add-vehicle-swap D8) the shape check is named invoice_installment_shape_check.
 */
class FinalInvoiceMigrationTest {

    static Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure().dataSource(ds).locations("classpath:db/migration").target(target).load();
    }

    @Test
    void v1RowsSurviveV2AndTheConstraintsAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "1").migrate();
            UUID contract = UUID.randomUUID(), old = UUID.randomUUID();
            jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                    + "due_date, amount, status, created_at, version) values (?, ?, ?, 'Old GmbH', 1, 48, date '2027-01-18', "
                    + "date '2027-02-01', 316.67, 'SCHEDULED', now(), 0)", old, contract, UUID.randomUUID());

            flyway(ds, "latest").migrate();

            assertThat(jdbc.queryForObject("select kind from invoice where id = ?", String.class, old)).isEqualTo("INSTALLMENT");
            List<String> checks = jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass "
                    + "and contype = 'c'", String.class);
            assertThat(checks).contains("invoice_kind_values_check", "invoice_installment_shape_check", "invoice_amount_positive_check")
                    .doesNotContain("invoice_amount_check", "invoice_final_shape_check"); // V9 renamed the shape check
            assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice_damage'::regclass "
                    + "and contype = 'c'", String.class)).contains("invoice_damage_amount_check");

            // accepted: a FINAL without installment numbers, also at 0.00
            insert(jdbc, UUID.randomUUID(), contract, "FINAL", null, null, "958.05");
            UUID zeroContract = UUID.randomUUID();
            insert(jdbc, UUID.randomUUID(), zeroContract, "FINAL", null, null, "0.00");

            // rejected shapes
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), "FINAL", 2, 48, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_installment_shape_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), "INSTALLMENT", null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_installment_shape_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), "INSTALLMENT", 1, 48, "0.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_amount_positive_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), "FINAL", null, null, "-1.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_amount_positive_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), UUID.randomUUID(), "OTHER", null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_kind_values_check");
            assertThatThrownBy(() -> insert(jdbc, UUID.randomUUID(), contract, "FINAL", null, null, "5.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_final_idx");
            UUID inv = jdbc.queryForObject("select id from invoice where contract_id = ? and kind = 'FINAL'", UUID.class, zeroContract);
            assertThatThrownBy(() -> jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) "
                    + "values (?, 1, 'Dent', 20000.01)", inv))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_damage_amount_check");
        }
    }

    static void insert(JdbcTemplate jdbc, UUID id, UUID contract, String kind, Integer installment, Integer installments, String amount) {
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, issue_date, "
                + "due_date, amount, status, created_at, version) values (?, ?, ?, 'New GmbH', ?, ?, ?, date '2027-08-15', "
                + "date '2027-08-29', ?, 'ISSUED', now(), 0)", id, contract, UUID.randomUUID(), kind, installment, installments,
                new BigDecimal(amount));
    }
}
