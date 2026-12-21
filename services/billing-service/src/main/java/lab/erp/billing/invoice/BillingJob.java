package lab.erp.billing.invoice;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lab.erp.billing.invoice.LateFees.Kind;
import lab.erp.billing.invoice.LateFees.Line;
import lab.erp.billing.invoice.LateFees.Payment;
import lab.erp.tenancy.SysJdbc;
import lab.erp.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Design D6: issues invoices, marks them overdue and writes late fees. Safe to run any number of times. */
@Component
class BillingJob {

    private static final Logger log = LoggerFactory.getLogger(BillingJob.class);
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final int ATTEMPTS = 3;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final CreditBalance balances;
    private final SysJdbc sys;
    private final TransactionTemplate read;

    BillingJob(JdbcTemplate jdbc, Clock clock, PlatformTransactionManager tm, CreditBalance balances, SysJdbc sys) {
        this.jdbc = jdbc;
        this.sys = sys;
        this.read = new TransactionTemplate(tm);
        this.clock = clock;
        this.balances = balances;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(cron = "${erp.billing.job.cron:0 5 0 * * *}", zone = "Europe/Berlin")
    void scheduled() {
        runLogged("scheduled");
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        runLogged("startup");
    }

    private void runLogged(String kind) {
        try {
            run(today());
        } catch (RuntimeException e) {
            log.warn("{} billing run failed: {}", kind, e.getClass().getSimpleName());
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(BERLIN));
    }

    /** Walks the tenants one by one; a tenant that fails is logged and the others still run (ADR 0025). */
    void run(LocalDate businessDate) {
        List<String> tenants = sys.template().queryForList("select tenant_id from invoice union select tenant_id from credit_balance "
                + "order by 1", String.class);
        for (String tenant : tenants) {
            try {
                TenantContext.runAs(tenant, () -> runTenant(businessDate));
            } catch (RuntimeException e) {
                log.error("Billing run failed for tenant {}: {}", tenant, e.getClass().getSimpleName());
            }
        }
    }

    private void runTenant(LocalDate businessDate) {
        // ponytail: reloads every OVERDUE invoice daily, capped ones too; add "and late_fees < cap" filter if the table grows
        // The tenant setting lives in a transaction, so the lists are read inside one.
        List<UUID> ids = read.execute(s -> jdbc.queryForList("select id from invoice where (status = 'SCHEDULED' and issue_date <= ?) "
                + "or (status = 'ISSUED' and due_date < ?) or status = 'OVERDUE'", UUID.class, businessDate, businessDate));
        for (UUID id : ids) {
            for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
                try {
                    tx.executeWithoutResult(s -> handle(id, businessDate));
                    break;
                } catch (OptimisticLockingFailureException e) {
                    if (attempt == ATTEMPTS) log.warn("Invoice {} changed under the job, left for the next run", id);
                } catch (RuntimeException e) {
                    log.error("Billing job failed for invoice {}: {}", id, e.getClass().getSimpleName());
                    break;
                }
            }
        }
        // ponytail: scans every positive balance daily; fine while few contracts hold credit
        for (UUID contractId : read.execute(s -> jdbc.queryForList("select contract_id from credit_balance where balance > 0.00", UUID.class))) {
            try {
                tx.executeWithoutResult(s -> balances.apply(contractId, businessDate));
            } catch (RuntimeException e) {
                log.error("Credit balance pass failed for contract {}: {}", contractId, e.getClass().getSimpleName());
            }
        }
    }

    private void handle(UUID id, LocalDate d) {
        var rows = jdbc.queryForList("select amount, due_date, issue_date, status, late_fees, paid, fees_waived, waived_at, version "
                + "from invoice where id = ?", id);
        if (rows.isEmpty()) return;
        var r = rows.get(0);
        BigDecimal amount = (BigDecimal) r.get("amount");
        LocalDate due = ((java.sql.Date) r.get("due_date")).toLocalDate();
        LocalDate issue = ((java.sql.Date) r.get("issue_date")).toLocalDate();
        String status = (String) r.get("status");
        BigDecimal fees = (BigDecimal) r.get("late_fees");
        BigDecimal paid = (BigDecimal) r.get("paid");
        BigDecimal waived = (BigDecimal) r.get("fees_waived");
        boolean feesWaived = r.get("waived_at") != null;
        long version = (Long) r.get("version");

        LocalDate issuedOn = null;
        if (status.equals("SCHEDULED") && !issue.isAfter(d)) {
            status = "ISSUED";
            issuedOn = d;
        }
        if (status.equals("ISSUED") && due.isBefore(d) && amount.add(fees).subtract(waived).subtract(paid).signum() > 0) {
            status = "OVERDUE";
        }
        List<Line> lines = List.of();
        if (status.equals("OVERDUE") && !feesWaived) {
            List<Payment> payments = jdbc.query("select paid_on, amount from invoice_payment where invoice_id = ?",
                    (rs, i) -> new Payment(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2)), id);
            List<Line> existing = jdbc.query("select fee_date, kind, amount from late_fee where invoice_id = ?",
                    (rs, i) -> new Line(rs.getObject(1, LocalDate.class), Kind.valueOf(rs.getString(2)), rs.getBigDecimal(3)), id);
            lines = LateFees.newLines(amount, due, payments, existing, d);
        }
        BigDecimal added = lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (status.equals(r.get("status")) && lines.isEmpty()) return;

        int n = jdbc.update("update invoice set status = ?, issued_on = coalesce(?, issued_on), late_fees = late_fees + ?, "
                + "version = version + 1 where id = ? and version = ?", status, issuedOn, added, id, version);
        if (n == 0) throw new OptimisticLockingFailureException("invoice " + id + " changed");
        for (Line l : lines) {
            jdbc.update("insert into late_fee (invoice_id, fee_date, kind, amount) values (?, ?, ?, ?)",
                    id, l.feeDate(), l.kind().name(), l.amount());
        }
    }
}
