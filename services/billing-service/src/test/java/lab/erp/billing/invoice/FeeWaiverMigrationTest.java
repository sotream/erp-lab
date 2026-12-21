package lab.erp.billing.invoice;

import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.flyway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lab.erp.billing.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Design D1 migration test: a V4 database with a settled overdue invoice, migrated to V5; named checks and rejected shapes. */
class FeeWaiverMigrationTest {

    @Test
    void v4RowsSurviveV5AndTheChecksAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            flyway(ds, "4").migrate();
            UUID old = UUID.randomUUID();
            FinalInvoiceMigrationTest.insert(jdbc, old, UUID.randomUUID(), "INSTALLMENT", 1, 48, "316.67");
            jdbc.update("update invoice set late_fees = 10.32, paid = 326.99 where id = ?", old); // paid up to the V1 limit

            flyway(ds, "5").migrate();

            var row = jdbc.queryForMap("select fees_waived, waiver_reason, waived_by, waived_at, paid from invoice where id = ?", old);
            assertThat((BigDecimal) row.get("fees_waived")).isEqualByComparingTo("0.00");
            assertThat(row.get("waiver_reason")).isNull();
            assertThat(row.get("waived_by")).isNull();
            assertThat(row.get("waived_at")).isNull();
            assertThat((BigDecimal) row.get("paid")).isEqualByComparingTo("326.99");

            List<String> checks = jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass "
                    + "and contype = 'c'", String.class);
            assertThat(checks).contains("invoice_paid_check", "invoice_waiver_shape_check", "invoice_fees_waived_check",
                    "invoice_late_return_shape_check").doesNotContain("invoice_check");

            // accepted: no waiver; a waiver of the open fees; payment up to the new total
            insert(jdbc, "10.32", "326.99", "0", null, null, null);
            insert(jdbc, "10.32", "316.67", "10.32", "'Goodwill'", "'accountant'", "now()");
            insert(jdbc, "10.32", "320.00", "6.99", "'Goodwill'", "'accountant'", "now()");

            // rejected shapes
            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "10.32", null, null, null);                      // amount without a record
            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "10.32", "'Goodwill'", "'accountant'", null);    // no time
            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "0", "'Goodwill'", "'accountant'", "now()");     // record without amount
            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "0", "'Goodwill'", null, null);                  // partly set
            reject(jdbc, "invoice_fees_waived_check", "10.32", "0", "10.33", "'Goodwill'", "'accountant'", "now()");  // more than the fees
            reject(jdbc, "invoice_paid_check", "10.32", "320.00", "10.32", "'Goodwill'", "'accountant'", "now()");    // paid above the new total
            reject(jdbc, "invoice_paid_check", "10.32", "326.99", "10.32", "'Goodwill'", "'accountant'", "now()");
            reject(jdbc, "invoice_paid_check", "10.32", "326.99", "0", null, null, null, "paid 327.00", "327.00");     // the V1 limit still holds
        }
    }

    /** Spec "Existing waivers survive the migration" and "Blank reason in the database", design D2. */
    @Test
    void v5WaiverSurvivesV6AndBlankReasonsAreRejected() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            flyway(ds, "5").migrate();
            UUID waived = UUID.randomUUID();
            jdbc.update(sql("10.32", "316.67", "10.32", "'Goodwill'", "'accountant'", "now()"), waived, UUID.randomUUID(), UUID.randomUUID());

            flyway(ds, "6").migrate();

            var row = jdbc.queryForMap("select fees_waived, waiver_reason, waived_by, waived_at from invoice where id = ?", waived);
            assertThat((BigDecimal) row.get("fees_waived")).isEqualByComparingTo("10.32");
            assertThat(row.get("waiver_reason")).isEqualTo("Goodwill");
            assertThat(row.get("waived_by")).isEqualTo("accountant");
            assertThat(row.get("waived_at")).isNotNull();
            List<String> checks = jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass "
                    + "and contype = 'c'", String.class);
            assertThat(checks).contains("invoice_waiver_shape_check");

            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "10.32", "''", "'accountant'", "now()");
            reject(jdbc, "invoice_waiver_shape_check", "10.32", "0", "10.32", "'   '", "'accountant'", "now()");
            insert(jdbc, "10.32", "316.67", "10.32", "'Goodwill'", "'accountant'", "now()"); // a real reason is still accepted
        }
    }

    static String sql(String lateFees, String paid, String waived, String reason, String by, String at) {
        return "insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, due_date, "
                + "amount, late_fees, paid, status, created_at, version, fees_waived, waiver_reason, waived_by, waived_at) "
                + "values (?, ?, ?, 'New GmbH', 1, 48, date '2027-01-18', date '2027-02-01', 316.67, " + lateFees + ", " + paid
                + ", 'OVERDUE', now(), 0, " + waived + ", " + (reason == null ? "null" : reason) + ", " + (by == null ? "null" : by)
                + ", " + (at == null ? "null" : at) + ")";
    }

    static void insert(JdbcTemplate jdbc, String lateFees, String paid, String waived, String reason, String by, String at) {
        jdbc.update(sql(lateFees, paid, waived, reason, by, at), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    static void reject(JdbcTemplate jdbc, String constraint, String lateFees, String paid, String waived, String reason,
            String by, String at) {
        assertThatThrownBy(() -> insert(jdbc, lateFees, paid, waived, reason, by, at))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    static void reject(JdbcTemplate jdbc, String constraint, String lateFees, String paid, String waived, String reason,
            String by, String at, String ignoredLabel, String ignoredPaid) {
        reject(jdbc, constraint, lateFees, ignoredPaid, waived, reason, by, at);
    }
}
