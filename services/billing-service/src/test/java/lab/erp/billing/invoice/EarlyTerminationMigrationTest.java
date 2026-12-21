package lab.erp.billing.invoice;

import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.flyway;
import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.insert;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import lab.erp.billing.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Design D7 migration test: a V6 database with a final invoice, migrated to V7; the named shape check and its rejected shapes. */
class EarlyTerminationMigrationTest {

    /** Amount 20000.00, above every principal plus penalty used here, so only the shape under test can fail. */
    static void early(JdbcTemplate jdbc, UUID id, String kind, Integer voided, String principal, String penalty) {
        early(jdbc, id, kind, voided, principal, penalty, "20000.00");
    }

    static void early(JdbcTemplate jdbc, UUID id, String kind, Integer voided, String principal, String penalty, String amount) {
        Integer installment = kind.equals("FINAL") ? null : 1;
        Integer installments = kind.equals("FINAL") ? null : 48;
        insert(jdbc, id, UUID.randomUUID(), kind, installment, installments, amount);
        jdbc.update("update invoice set installments_voided = ?, remaining_principal = ?, termination_penalty = ? where id = ?",
                voided, principal == null ? null : new BigDecimal(principal), penalty == null ? null : new BigDecimal(penalty), id);
    }

    @Test
    void v6FinalInvoicesKeepNullColumnsAndTheShapeCheckIsNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "6").migrate();
            UUID contract = UUID.randomUUID(), old = UUID.randomUUID();
            insert(jdbc, old, contract, "FINAL", null, null, "958.05");

            flyway(ds, "latest").migrate();

            var row = jdbc.queryForMap("select installments_voided, remaining_principal, termination_penalty from invoice where id = ?", old);
            assertThat(row.get("installments_voided")).isNull();
            assertThat(row.get("remaining_principal")).isNull();
            assertThat(row.get("termination_penalty")).isNull();
            assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass and contype = 'c'",
                    String.class)).contains("invoice_early_termination_shape_check");

            // accepted: all three set on a FINAL, also at 0.00 principal; all null
            early(jdbc, UUID.randomUUID(), "FINAL", 41, "10420.98", "312.63");
            early(jdbc, UUID.randomUUID(), "FINAL", 2, "0.00", "0.00");
            early(jdbc, UUID.randomUUID(), "FINAL", null, null, null);
            // accepted: amount (100.00) equal to remaining_principal + termination_penalty
            early(jdbc, UUID.randomUUID(), "FINAL", 3, "97.09", "2.91", "100.00");

            String check = "invoice_early_termination_shape_check";
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 41, null, null))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 41, "10420.98", null))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", null, "10420.98", "312.63"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "INSTALLMENT", 41, "10420.98", "312.63"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 0, "10420.98", "312.63"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 41, "-0.01", "312.63"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            // rejected: amount (100.00) below remaining_principal + termination_penalty
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 3, "97.09", "2.92", "100.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
            assertThatThrownBy(() -> early(jdbc, UUID.randomUUID(), "FINAL", 41, "10420.98", "-0.01"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(check);
        }
    }
}
