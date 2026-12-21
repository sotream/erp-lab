package lab.erp.billing.invoice;

import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.flyway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import lab.erp.billing.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Design D8 migration test: a V3 database with a final invoice, migrated to V4; the named shape constraint and rejected shapes. */
class LateReturnMigrationTest {

    static final String COLS = "contract_end, days_late, monthly_payment, late_return_charge";

    @Test
    void v3FinalInvoiceKeepsNullColumnsAndV4ConstraintRejectsBadShapes() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            flyway(ds, "3").migrate();
            UUID old = UUID.randomUUID();
            FinalInvoiceMigrationTest.insert(jdbc, old, UUID.randomUUID(), "FINAL", null, null, "958.05");

            flyway(ds, "4").migrate();

            // an existing final invoice keeps null columns: no backfill
            var row = jdbc.queryForMap("select " + COLS + " from invoice where id = ?", old);
            assertThat(row.values()).as("late-return columns of a V3 row").containsOnlyNulls();
            assertThat(jdbc.queryForObject("select amount from invoice where id = ?", java.math.BigDecimal.class, old))
                    .isEqualByComparingTo("958.05");

            List<String> checks = jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass "
                    + "and contype = 'c'", String.class);
            assertThat(checks).contains("invoice_late_return_shape_check", "invoice_final_shape_check");

            // accepted: all null, or all set on a FINAL, also a 0.00 charge
            insertLate(jdbc, "FINAL", null, null, null, null);
            insertLate(jdbc, "FINAL", "date '2031-01-01'", "10", "316.67", "105.56");
            insertLate(jdbc, "FINAL", "date '2031-01-01'", "1", "0.01", "0.00");

            // rejected shapes
            reject(jdbc, "FINAL", "date '2031-01-01'", null, null, null);               // partly set
            reject(jdbc, "FINAL", "date '2031-01-01'", "10", "316.67", null);           // charge missing
            reject(jdbc, "FINAL", null, "10", "316.67", "105.56");                      // contract end missing
            reject(jdbc, "FINAL", "date '2031-01-01'", "0", "316.67", "0.00");          // days late not above 0
            reject(jdbc, "FINAL", "date '2031-01-01'", "-1", "316.67", "105.56");
            reject(jdbc, "FINAL", "date '2031-01-01'", "10", "0.00", "105.56");         // monthly payment not above 0
            reject(jdbc, "FINAL", "date '2031-01-01'", "10", "-1.00", "105.56");
            reject(jdbc, "FINAL", "date '2031-01-01'", "10", "316.67", "-0.01");        // negative charge
            // an installment never has a late-return line
            assertThatThrownBy(() -> jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, "
                    + "installments, issue_date, due_date, amount, status, created_at, version, " + COLS + ") values (?, ?, ?, 'New GmbH', "
                    + "'INSTALLMENT', 1, 48, date '2031-01-11', date '2031-01-25', 10.00, 'ISSUED', now(), 0, date '2031-01-01', 10, "
                    + "316.67, 105.56)", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_late_return_shape_check");
        }
    }

    static String values(String kind, String end, String days, String monthly, String charge) {
        return (kind.equals("FINAL") ? "null, null" : "1, 48") + ", date '2031-01-11', date '2031-01-25', 10.00, 'ISSUED', now(), 0, "
                + (end == null ? "null" : end) + ", " + days + ", " + monthly + ", " + charge;
    }

    static void insertLate(JdbcTemplate jdbc, String kind, String end, String days, String monthly, String charge) {
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, issue_date, "
                + "due_date, amount, status, created_at, version, " + COLS + ") values (?, ?, ?, 'New GmbH', '" + kind + "', "
                + values(kind, end, days, monthly, charge) + ")", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    static void reject(JdbcTemplate jdbc, String kind, String end, String days, String monthly, String charge) {
        assertThatThrownBy(() -> insertLate(jdbc, kind, end, days, monthly, charge))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_late_return_shape_check");
    }
}
