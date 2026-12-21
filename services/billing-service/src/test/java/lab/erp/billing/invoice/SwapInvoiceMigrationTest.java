package lab.erp.billing.invoice;

import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.flyway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lab.erp.billing.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Design D8 (add-vehicle-swap): a V8 database with an installment and a final invoice, migrated to V9. Renamed shape check,
 * named checks, the unique swap index, rejected shapes. Columns used: {@code swap_id}, {@code swap_date}, {@code
 * km_excess_billed} (V9) and the V2 excess columns.
 */
class SwapInvoiceMigrationTest {

    static final String SHAPE = "invoice_swap_shape_check";

    static void insert(JdbcTemplate jdbc, String kind, Integer installment, Integer installments, UUID swapId, String swapDate,
            Integer months, Integer allowance, Integer billed, UUID returnId, String amount) {
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, installment, installments, issue_date, "
                + "due_date, amount, status, created_at, version, swap_id, swap_date, months_of_use, km_per_year, km_allowance, "
                + "km_driven, km_excess, km_excess_billed, excess_charge, return_id) "
                + "values (?, ?, ?, 'Swap GmbH', ?, ?, ?, date '2027-05-10', date '2027-05-24', ?, 'ISSUED', now(), 0, "
                + "?, ?::date, ?, 15000, ?, 7500, 1250, ?, 187.50, ?)",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), kind, installment, installments, new BigDecimal(amount),
                swapId, swapDate, months, allowance, billed, returnId);
    }

    /** A valid SWAP row with one field changed by the caller through the arguments. */
    static void swap(JdbcTemplate jdbc, UUID swapId, Integer months, Integer allowance, Integer billed) {
        insert(jdbc, "SWAP", null, null, swapId, "2027-05-10", months, allowance, billed, null, "607.50");
    }

    @Test
    void v8RowsSurviveV9AndTheConstraintsAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "8").migrate();
            UUID contract = UUID.randomUUID(), inst = UUID.randomUUID(), fin = UUID.randomUUID();
            FinalInvoiceMigrationTest.insert(jdbc, inst, contract, "INSTALLMENT", 1, 48, "316.67");
            FinalInvoiceMigrationTest.insert(jdbc, fin, contract, "FINAL", null, null, "958.05");
            Map<String, Object> instBefore = jdbc.queryForMap("select * from invoice where id = ?", inst);
            Map<String, Object> finBefore = jdbc.queryForMap("select * from invoice where id = ?", fin);

            flyway(ds, "latest").migrate();

            // existing rows unchanged, the new columns null
            Map<String, Object> instAfter = jdbc.queryForMap("select * from invoice where id = ?", inst);
            Map<String, Object> finAfter = jdbc.queryForMap("select * from invoice where id = ?", fin);
            for (var e : instBefore.entrySet()) assertThat(instAfter).containsEntry(e.getKey(), e.getValue());
            for (var e : finBefore.entrySet()) assertThat(finAfter).containsEntry(e.getKey(), e.getValue());
            for (String col : List.of("swap_id", "swap_date", "km_excess_billed")) {
                assertThat(instAfter).containsEntry(col, null);
                assertThat(finAfter).containsEntry(col, null);
            }

            // names
            assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass and contype = 'c'",
                    String.class))
                    .contains("invoice_kind_values_check", "invoice_installment_shape_check", SHAPE, "invoice_km_excess_billed_check",
                            "invoice_amount_positive_check")
                    .doesNotContain("invoice_final_shape_check");
            assertThat(jdbc.queryForList("select indexname from pg_indexes where tablename = 'invoice'", String.class))
                    .contains("invoice_swap_idx", "invoice_final_idx");

            // accepted: a SWAP with all its parts (billed 0 and billed > 0), a FINAL with and without billed km, no installments
            swap(jdbc, UUID.randomUUID(), 5, 6250, 0);
            swap(jdbc, UUID.randomUUID(), 8, 10000, 1250);
            jdbc.update("update invoice set km_excess_billed = 1250 where id = ?", fin);
            jdbc.update("update invoice set km_excess_billed = null where id = ?", fin);

            // rejected: swap columns on a non-SWAP row
            assertThatThrownBy(() -> insert(jdbc, "FINAL", null, null, UUID.randomUUID(), null, null, null, null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "FINAL", null, null, null, "2027-05-10", null, null, null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "INSTALLMENT", 2, 48, UUID.randomUUID(), null, null, null, null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "INSTALLMENT", 3, 48, null, "2027-05-10", null, null, null, null, "10.00"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);

            // rejected: a SWAP row without a part
            assertThatThrownBy(() -> swap(jdbc, UUID.randomUUID(), null, 6250, 0))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> swap(jdbc, UUID.randomUUID(), 5, null, 0))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> swap(jdbc, UUID.randomUUID(), 5, 6250, null))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "SWAP", null, null, null, "2027-05-10", 5, 6250, 0, null, "607.50"))
                    .as("no swap id").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "SWAP", null, null, UUID.randomUUID(), null, 5, 6250, 0, null, "607.50"))
                    .as("no swap date").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);
            assertThatThrownBy(() -> insert(jdbc, "SWAP", null, null, UUID.randomUUID(), "2027-05-10", 5, 6250, 0, UUID.randomUUID(),
                    "607.50")).as("a return id").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(SHAPE);

            // rejected: installment numbers on a SWAP, a negative or an installment's billed km, a second invoice of one swap
            assertThatThrownBy(() -> insert(jdbc, "SWAP", 1, 48, UUID.randomUUID(), "2027-05-10", 5, 6250, 0, null, "607.50"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_installment_shape_check");
            assertThatThrownBy(() -> jdbc.update("update invoice set km_excess_billed = -1 where id = ?", fin))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_km_excess_billed_check");
            assertThatThrownBy(() -> jdbc.update("update invoice set km_excess_billed = 0 where id = ?", inst))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_km_excess_billed_check");
            UUID again = UUID.randomUUID();
            swap(jdbc, again, 5, 6250, 0);
            assertThatThrownBy(() -> swap(jdbc, again, 5, 6250, 0))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("invoice_swap_idx");
        }
    }
}
