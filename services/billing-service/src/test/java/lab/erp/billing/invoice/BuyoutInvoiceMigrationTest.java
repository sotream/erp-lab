package lab.erp.billing.invoice;

import static lab.erp.billing.invoice.FinalInvoiceMigrationTest.flyway;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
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
 * Design D8 (add-vehicle-buyout): a V9 database with an installment, a FINAL (with its V4 and V7 parts) and a SWAP invoice,
 * migrated to V10. Renamed checks keep their names, {@code invoice_buyout_shape_check} and {@code invoice_closing_idx} exist,
 * rejected shapes, existing rows unchanged. New columns: {@code buyout_date}, {@code residual_value}.
 */
class BuyoutInvoiceMigrationTest {

    /** A row of the given kind; {@code extra} maps a column to a SQL literal. Amount and kind are the caller's. */
    static void row(JdbcTemplate jdbc, UUID contract, String kind, String amount, Map<String, String> extra) {
        Map<String, String> c = new LinkedHashMap<>();
        c.put("id", "'" + UUID.randomUUID() + "'");
        c.put("contract_id", "'" + contract + "'");
        c.put("customer_id", "'" + UUID.randomUUID() + "'");
        c.put("customer_name", "'Buyout GmbH'");
        c.put("kind", "'" + kind + "'");
        c.put("issue_date", "date '2030-12-10'");
        c.put("due_date", "date '2030-12-24'");
        c.put("amount", amount);
        c.put("status", "'ISSUED'");
        c.put("created_at", "now()");
        c.put("version", "0");
        c.putAll(extra);
        jdbc.execute("insert into invoice (" + String.join(", ", c.keySet()) + ") values (" + String.join(", ", c.values()) + ")");
    }

    /** A valid BUYOUT in the window: residual 7200.00, one voided installment of principal 279.97, amount 7479.97. */
    static Map<String, String> window() {
        return new LinkedHashMap<>(Map.of("buyout_date", "date '2030-12-10'", "residual_value", "7200.00", "installments_voided", "1",
                "remaining_principal", "279.97"));
    }

    static Map<String, String> with(Map<String, String> base, String... kv) {
        Map<String, String> m = new LinkedHashMap<>(base);
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static void rejected(String message, Runnable insert) {
        assertThatThrownBy(insert::run).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(message);
    }

    @Test
    void v9RowsSurviveV10AndTheConstraintsAreNamed() {
        try (var pg = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)) {
            pg.start();
            var ds = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(ds);
            // V11 (tenant isolation) grants to the system login and fills tenant_id from the session setting
            jdbc.execute("create role billing_sys");
            jdbc.execute("alter database " + pg.getDatabaseName() + " set app.tenant_id = 'acme'");
            flyway(ds, "9").migrate();
            UUID contract = UUID.randomUUID(), inst = UUID.randomUUID(), fin = UUID.randomUUID(), swapId = UUID.randomUUID();
            FinalInvoiceMigrationTest.insert(jdbc, inst, contract, "INSTALLMENT", 1, 48, "316.67");
            FinalInvoiceMigrationTest.insert(jdbc, fin, contract, "FINAL", null, null, "958.05");
            jdbc.update("update invoice set installments_voided = 3, remaining_principal = 97.09, termination_penalty = 2.91, "
                    + "contract_end = date '2031-01-01', days_late = 10, monthly_payment = 316.67, late_return_charge = 105.56 where id = ?", fin);
            SwapInvoiceMigrationTest.swap(jdbc, swapId, 5, 6250, 0);
            UUID swap = jdbc.queryForObject("select id from invoice where swap_id = ?", UUID.class, swapId);
            Map<String, Map<String, Object>> before = new LinkedHashMap<>();
            for (UUID id : List.of(inst, fin, swap)) before.put(id.toString(), jdbc.queryForMap("select * from invoice where id = ?", id));

            flyway(ds, "latest").migrate();

            for (var e : before.entrySet()) {
                Map<String, Object> after = jdbc.queryForMap("select * from invoice where id = ?", UUID.fromString(e.getKey()));
                for (var col : e.getValue().entrySet()) assertThat(after).containsEntry(col.getKey(), col.getValue());
                assertThat(after).containsEntry("buyout_date", null).containsEntry("residual_value", null);
            }
            assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid = 'invoice'::regclass and contype = 'c'",
                    String.class))
                    .contains("invoice_kind_values_check", "invoice_amount_positive_check", "invoice_late_return_shape_check",
                            "invoice_early_termination_shape_check", "invoice_installment_shape_check", "invoice_swap_shape_check",
                            "invoice_buyout_shape_check");
            assertThat(jdbc.queryForList("select indexname from pg_indexes where tablename = 'invoice'", String.class))
                    .contains("invoice_closing_idx", "invoice_final_idx", "invoice_swap_idx");

            // accepted: the window, after the end (rent only), a zero residual at 0.00
            UUID a = UUID.randomUUID(), b = UUID.randomUUID(), z = UUID.randomUUID();
            row(jdbc, a, "BUYOUT", "7479.97", window());
            row(jdbc, b, "BUYOUT", "7305.56", Map.of("buyout_date", "date '2031-01-11'", "residual_value", "7200.00",
                    "contract_end", "date '2031-01-01'", "days_late", "10", "monthly_payment", "316.67", "late_return_charge", "105.56"));
            row(jdbc, z, "BUYOUT", "0.00", Map.of("buyout_date", "date '2030-12-20'", "residual_value", "0.00"));
            row(jdbc, UUID.randomUUID(), "BUYOUT", "100.00", Map.of("buyout_date", "date '2030-12-20'", "residual_value", "100.00"));

            String shape = "invoice_buyout_shape_check", early = "invoice_early_termination_shape_check";
            // rejected: a BUYOUT without its parts, or with another kind's parts
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00", Map.of("residual_value", "7200.00")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00", Map.of("buyout_date", "date '2030-12-20'")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00", Map.of()));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "-0.01")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "100.00",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "7200.00"))); // amount below the residual
            for (String part : new String[] {"return_id", "swap_id"}) {
                rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00",
                        Map.of("buyout_date", "date '2030-12-20'", "residual_value", "7200.00", part, "'" + UUID.randomUUID() + "'")));
            }
            for (String part : new String[] {"months_of_use", "km_per_year", "km_allowance", "km_driven", "km_excess", "km_excess_billed",
                    "excess_charge"}) {
                rejected(shape, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00",
                        Map.of("buyout_date", "date '2030-12-20'", "residual_value", "7200.00", part, "1")));
            }
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "FINAL", "10.00", Map.of("residual_value", "7200.00")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "FINAL", "10.00", Map.of("buyout_date", "date '2030-12-20'")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "SWAP", "10.00", Map.of("buyout_date", "date '2030-12-20'")));
            rejected(shape, () -> row(jdbc, UUID.randomUUID(), "INSTALLMENT", "10.00",
                    Map.of("installment", "2", "installments", "48", "residual_value", "1.00")));

            // rejected: the early-termination part of a BUYOUT has no penalty and a positive count
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97", with(window(), "termination_penalty", "8.40")));
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97", with(window(), "termination_penalty", "0.00")));
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97", with(window(), "installments_voided", "0")));
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97", with(window(), "remaining_principal", "-0.01")));
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "7200.00", "installments_voided", "1")));
            rejected(early, () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "100.00",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "0.00", "installments_voided", "1",
                            "remaining_principal", "279.97"))); // amount below the voided principal

            // rejected: rent shape (days_late > 0, all four parts) and a late shape on an INSTALLMENT
            rejected("invoice_late_return_shape_check", () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00", Map.of(
                    "buyout_date", "date '2031-01-01'", "residual_value", "7200.00", "contract_end", "date '2031-01-01'", "days_late", "0",
                    "monthly_payment", "316.67", "late_return_charge", "0.00")));
            rejected("invoice_late_return_shape_check", () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "7200.00",
                    Map.of("buyout_date", "date '2031-01-11'", "residual_value", "7200.00", "days_late", "10")));
            rejected("invoice_late_return_shape_check", () -> row(jdbc, UUID.randomUUID(), "INSTALLMENT", "316.67", Map.of(
                    "installment", "2", "installments", "48", "contract_end", "date '2031-01-01'", "days_late", "10",
                    "monthly_payment", "316.67", "late_return_charge", "105.56")));

            // rejected: amounts (0.00 only for FINAL and BUYOUT) and kinds
            rejected("invoice_amount_positive_check", () -> row(jdbc, UUID.randomUUID(), "BUYOUT", "-1.00",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "0.00")));
            rejected("invoice_amount_positive_check", () -> row(jdbc, UUID.randomUUID(), "INSTALLMENT", "0.00",
                    Map.of("installment", "2", "installments", "48")));
            rejected("invoice_kind_values_check", () -> row(jdbc, UUID.randomUUID(), "OTHER", "10.00", Map.of()));

            // rejected: a second closing invoice of one contract, in every order and pairing
            rejected("invoice_closing_idx", () -> row(jdbc, a, "BUYOUT", "7479.97", window()));
            rejected("invoice_closing_idx", () -> row(jdbc, contract, "BUYOUT", "7200.00",
                    Map.of("buyout_date", "date '2030-12-20'", "residual_value", "7200.00"))); // the contract has a FINAL
            rejected("invoice_closing_idx", () -> row(jdbc, a, "FINAL", "10.00", Map.of())); // the contract has a BUYOUT
            // accepted: the SWAP and installments of a contract with a BUYOUT; another contract's BUYOUT
            row(jdbc, a, "SWAP", "607.50", Map.of("swap_id", "'" + UUID.randomUUID() + "'", "swap_date", "date '2027-05-10'",
                    "months_of_use", "5", "km_per_year", "15000", "km_allowance", "6250", "km_driven", "7500", "km_excess", "1250",
                    "km_excess_billed", "0", "excess_charge", "187.50"));
            row(jdbc, UUID.randomUUID(), "BUYOUT", "7479.97", window());
        }
    }
}
