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

/** Spec "The database guards credit notes and balances", design D2, D4, D5: V7 database migrated to V8. */
class CreditNoteMigrationTest {

    /** Invoice at V7 columns plus the V8 ones, so it works for the rejected rows only after the migration. */
    static void invoice(JdbcTemplate jdbc, UUID id, String paid, String allocated, String credited) {
        invoice(jdbc, id, paid, allocated, credited, "PAID");
    }

    static void invoice(JdbcTemplate jdbc, UUID id, String paid, String allocated, String credited, String status) {
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                + "due_date, amount, paid, allocated, credited, status, created_at, version) values (?, ?, ?, 'New GmbH', 1, 48, "
                + "date '2027-01-18', date '2027-02-01', 316.67, " + paid + ", " + allocated + ", " + credited
                + ", '" + status + "', now(), 0)", id, UUID.randomUUID(), UUID.randomUUID());
    }

    static void note(JdbcTemplate jdbc, UUID invoiceId, String amount, String reasonLiteral) {
        jdbc.update("insert into credit_note (id, invoice_id, contract_id, amount, reason, issued_by, issued_at) "
                + "values (?, ?, ?, " + amount + ", " + reasonLiteral + ", 'accountant', now())",
                UUID.randomUUID(), invoiceId, UUID.randomUUID());
    }

    static void rejects(String constraint, Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    @Test
    void rejectedRows() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "7").migrate();
            flyway(ds, "latest").migrate();
            assertThat(jdbc.queryForObject("select max(version::int) from flyway_schema_history", Integer.class))
                    .as("V8 exists").isGreaterThanOrEqualTo(8);

            List<String> names = jdbc.queryForList("select conname from pg_constraint where contype = 'c' and conrelid in "
                    + "('credit_note'::regclass, 'credit_balance'::regclass, 'invoice'::regclass, 'invoice_payment'::regclass)",
                    String.class);
            assertThat(names).contains("credit_note_amount_check", "credit_note_reason_check", "credit_balance_not_negative_check",
                    "invoice_allocated_check", "invoice_credited_check", "invoice_credited_paid_check",
                    "invoice_payment_source_check");

            // accepted
            UUID inv = UUID.randomUUID();
            invoice(jdbc, inv, "316.67", "16.67", "300.00");
            note(jdbc, inv, "0.01", "'Goodwill'");
            note(jdbc, inv, "10.00", "E'Goodwill\\n'");
            jdbc.update("insert into credit_balance (contract_id, balance, updated_at) values (?, 0.00, now())", UUID.randomUUID());
            jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at, source) "
                    + "values (?, ?, 1.00, date '2027-02-03', 'system', now(), 'CREDIT')", UUID.randomUUID(), inv);

            // rejected
            rejects("credit_note_amount_check", () -> note(jdbc, inv, "0.00", "'Goodwill'"));
            rejects("credit_note_reason_check", () -> note(jdbc, inv, "1.00", "''"));
            rejects("credit_note_reason_check", () -> note(jdbc, inv, "1.00", "'   '"));
            rejects("credit_note_reason_check", () -> note(jdbc, inv, "1.00", "E'\\t\\n'"));
            rejects("credit_balance_not_negative_check", () -> jdbc.update(
                    "insert into credit_balance (contract_id, balance, updated_at) values (?, -0.01, now())", UUID.randomUUID()));
            rejects("invoice_allocated_check", () -> invoice(jdbc, UUID.randomUUID(), "10.00", "10.01", "0.00"));
            rejects("invoice_allocated_check", () -> invoice(jdbc, UUID.randomUUID(), "10.00", "-0.01", "0.00"));
            rejects("invoice_credited_check", () -> invoice(jdbc, UUID.randomUUID(), "100.00", "20.00", "80.01"));
            rejects("invoice_credited_check", () -> invoice(jdbc, UUID.randomUUID(), "100.00", "0.00", "-0.01"));
            rejects("invoice_credited_paid_check", () -> invoice(jdbc, UUID.randomUUID(), "100.00", "0.00", "10.00", "ISSUED"));
            rejects("invoice_payment_source_check", () -> jdbc.update(
                    "insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at, source) "
                            + "values (?, ?, 1.00, date '2027-02-03', 'system', now(), 'REFUND')", UUID.randomUUID(), inv));
        }
    }

    @Test
    void existingDataSurvivesTheMigration() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "7").migrate();
            UUID paid = UUID.randomUUID(), waived = UUID.randomUUID();
            jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                    + "due_date, amount, late_fees, paid, status, created_at, version) values (?, ?, ?, 'Old GmbH', 1, 48, "
                    + "date '2027-01-18', date '2027-02-01', 316.67, 10.32, 326.99, 'PAID', now(), 3)",
                    paid, UUID.randomUUID(), UUID.randomUUID());
            jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                    + "values (?, ?, 326.99, date '2027-02-04', 'accountant', now())", UUID.randomUUID(), paid);
            jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, issue_date, "
                    + "due_date, amount, late_fees, paid, status, created_at, version, fees_waived, waiver_reason, waived_by, "
                    + "waived_at) values (?, ?, ?, 'Old GmbH', 1, 48, date '2027-01-18', date '2027-02-01', 316.67, 10.32, 316.67, "
                    + "'PAID', now(), 4, 10.32, 'Goodwill', 'accountant', now())", waived, UUID.randomUUID(), UUID.randomUUID());
            jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                    + "values (?, ?, 316.67, date '2027-02-04', 'accountant', now())", UUID.randomUUID(), waived);

            flyway(ds, "latest").migrate();

            assertThat(jdbc.queryForObject("select max(version::int) from flyway_schema_history", Integer.class))
                    .as("V8 exists").isGreaterThanOrEqualTo(8);
            assertThat(jdbc.queryForList("select source from invoice_payment", String.class)).containsExactly("PAYMENT", "PAYMENT");
            for (UUID id : List.of(paid, waived)) {
                var row = jdbc.queryForMap("select credited, allocated from invoice where id = ?", id);
                assertThat((BigDecimal) row.get("credited")).isEqualByComparingTo("0.00");
                assertThat((BigDecimal) row.get("allocated")).isEqualByComparingTo("0.00");
            }
            assertThat(jdbc.queryForObject("select count(*) from credit_balance", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from credit_note", Integer.class)).isZero();
            var p = jdbc.queryForMap("select amount, late_fees, paid, status, version, fees_waived from invoice where id = ?", paid);
            assertThat((BigDecimal) p.get("paid")).isEqualByComparingTo("326.99");
            assertThat((BigDecimal) p.get("late_fees")).isEqualByComparingTo("10.32");
            assertThat(p.get("status")).isEqualTo("PAID");
            assertThat(((Number) p.get("version")).longValue()).isEqualTo(3);
            var w = jdbc.queryForMap("select paid, status, version, fees_waived, waiver_reason, waived_by from invoice where id = ?", waived);
            assertThat((BigDecimal) w.get("fees_waived")).isEqualByComparingTo("10.32");
            assertThat((BigDecimal) w.get("paid")).isEqualByComparingTo("316.67");
            assertThat(w.get("waiver_reason")).isEqualTo("Goodwill");
            assertThat(w.get("waived_by")).isEqualTo("accountant");
            assertThat(w.get("status")).isEqualTo("PAID");
            assertThat(((Number) w.get("version")).longValue()).isEqualTo(4);
        }
    }
}
