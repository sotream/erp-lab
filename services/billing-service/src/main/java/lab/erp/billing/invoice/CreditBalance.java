package lab.erp.billing.invoice;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Design D2 and D3: the contract's balance row is the lock; lock order is balance row, then invoices. */
@Component
public class CreditBalance {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    CreditBalance(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Creates the row if missing and locks it until the end of the transaction; returns the balance. */
    public BigDecimal lock(UUID contractId) {
        jdbc.update("insert into credit_balance (contract_id, balance, updated_at) values (?, 0, ?) "
                + "on conflict do nothing", contractId, Timestamp.from(clock.instant()));
        return jdbc.queryForObject("select balance from credit_balance where contract_id = ? for update",
                BigDecimal.class, contractId);
    }

    void add(UUID contractId, BigDecimal amount) {
        jdbc.update("update credit_balance set balance = balance + ?, updated_at = ? where contract_id = ?",
                amount, Timestamp.from(clock.instant()), contractId);
    }

    /** Pays ISSUED and OVERDUE invoices oldest due first with min(balance, outstanding), dated {@code date}. */
    void apply(UUID contractId, LocalDate date) {
        BigDecimal balance = lock(contractId);
        if (balance.signum() == 0) return;
        record Open(UUID id, BigDecimal outstanding) {}
        var open = jdbc.query("select id, amount + late_fees - fees_waived - paid from invoice where contract_id = ? "
                + "and status in ('ISSUED', 'OVERDUE') order by due_date, id for update",
                (rs, n) -> new Open(rs.getObject(1, UUID.class), rs.getBigDecimal(2)), contractId);
        for (Open o : open) {
            if (balance.signum() == 0) break;
            if (o.outstanding().signum() <= 0) continue;
            BigDecimal a = balance.min(o.outstanding());
            jdbc.update("update invoice set paid = paid + ?, allocated = allocated + ?, "
                    + "status = case when ? then 'PAID' else status end, version = version + 1 where id = ?",
                    a, a, a.compareTo(o.outstanding()) == 0, o.id());
            jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at, source) "
                    + "values (?, ?, ?, ?, 'system', ?, 'CREDIT')", UUID.randomUUID(), o.id(), a, date,
                    Timestamp.from(clock.instant()));
            balance = balance.subtract(a);
        }
        jdbc.update("update credit_balance set balance = ?, updated_at = ? where contract_id = ?",
                balance, Timestamp.from(clock.instant()), contractId);
    }
}
