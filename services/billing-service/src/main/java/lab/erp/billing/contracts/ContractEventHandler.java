package lab.erp.billing.contracts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lab.erp.billing.invoice.CreditBalance;
import lab.erp.billing.invoice.FinalCharge;
import lab.erp.billing.messaging.Outbox;
import lab.erp.messaging.ProcessedEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Idempotent consumer: the dedupe row and the business change commit together (ADR 0008). */
@Component
class ContractEventHandler {

    private static final Logger log = LoggerFactory.getLogger(ContractEventHandler.class);
    private static final int ISSUE_LEAD_DAYS = 14; // part of the specs
    private static final int FINAL_DUE_DAYS = 14;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Outbox outbox;
    private final ProcessedEvents processed;
    private final CreditBalance balances;

    ContractEventHandler(JdbcTemplate jdbc, Clock clock, Outbox outbox, ProcessedEvents processed, CreditBalance balances) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.outbox = outbox;
        this.processed = processed;
        this.balances = balances;
    }

    /** True when the event was handled or the contract already has invoices: no need to read the contract. */
    boolean alreadyKnown(ContractEvent e) {
        return jdbc.queryForObject("select exists (select 1 from processed_event where event_id = ?) "
                + "or exists (select 1 from invoice where contract_id = ? and kind = 'INSTALLMENT')", Boolean.class, e.eventId(), e.contractId());
    }

    /** {@code contract} is null for a skipped read; installments are stored only for a SIGNED, RETURNING or CLOSED one. */
    @Transactional
    void signed(ContractEvent e, ContractData contract) {
        if (!dedupe(e)) return;
        if (contract == null || !List.of("SIGNED", "BUYING_OUT", "RETURNING", "CLOSED").contains(contract.status())) return;
        Timestamp now = Timestamp.from(clock.instant());
        int total = contract.schedule().size();
        jdbc.batchUpdate("insert into invoice (id, contract_id, customer_id, customer_name, installment, installments, "
                + "issue_date, due_date, amount, status, created_at, version) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'SCHEDULED', ?, 0) on conflict (contract_id, installment) do nothing",
                contract.schedule(), contract.schedule().size(), (ps, r) -> {
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, e.contractId());
                    ps.setObject(3, contract.customerId());
                    ps.setString(4, contract.customerName());
                    ps.setInt(5, r.number());
                    ps.setInt(6, total);
                    ps.setObject(7, r.dueDate().minusDays(ISSUE_LEAD_DAYS));
                    ps.setObject(8, r.dueDate());
                    ps.setBigDecimal(9, r.payment());
                    ps.setTimestamp(10, now);
                });
    }

    /** Voids invoices not issued yet; the version bump makes a concurrent job write fail and retry. */
    @Transactional
    void cancelled(ContractEvent e) {
        if (!dedupe(e)) return;
        jdbc.update("update invoice set status = 'VOID', version = version + 1 "
                + "where contract_id = ? and status = 'SCHEDULED'", e.contractId());
    }

    /**
     * True when the event needs no reads: it was handled before, or the contract already has its final invoice, in
     * which case only the dedupe row and the reply are written (a second ContractReturned gets the reply again).
     */
    @Transactional
    boolean returnedKnown(ContractEvent e, String position) {
        if (jdbc.queryForObject("select exists (select 1 from processed_event where event_id = ?)", Boolean.class,
                e.eventId())) {
            return true;
        }
        var existing = jdbc.queryForList("select id, kind from invoice where contract_id = ? and kind in ('FINAL', 'BUYOUT')",
                e.contractId());
        if (existing.isEmpty()) return false;
        if (!dedupe(e)) return true;
        if (existing.getFirst().get("kind").equals("FINAL")) {
            outbox.event("FinalInvoiceIssued", e.contractId(), (UUID) existing.getFirst().get("id"));
        } else { // a reply would close a RETURNING contract with the buyout invoice; ids and offsets only
            log.error("Ignoring ContractReturned for contract {} at {}: it was bought out", e.contractId(), position);
        }
        return true;
    }

    /**
     * The final invoice, the voiding and the reply in one transaction; both arguments are null for a skipped read
     * (the dedupe row is still written). Both were checked by the caller. Returns true when this call recorded a skip:
     * a null argument, or locked installments that do not match the schedule rows (only the dedupe row is written;
     * the caller logs the skip). False for a duplicate event.
     */
    @Transactional
    boolean returned(ContractEvent e, ContractData contract, FleetReturn ret) {
        if (!dedupe(e)) return false;
        if (contract == null || ret == null) return true;
        // one swap or return of a contract at a time; each sees the SWAP invoices committed before it (design D8)
        balances.lock(e.contractId());
        var swaps = jdbc.queryForMap("select count(*) as n, coalesce(sum(km_excess), 0) as km from invoice "
                + "where contract_id = ? and kind = 'SWAP'", e.contractId());
        int billedKm = ((Number) swaps.get("km")).intValue();
        FinalCharge.Charge c = FinalCharge.compute(contract.startDate(), ret.returnDate(), contract.kmPerYear(),
                ret.startKm(), ret.odometerKm(), ret.priorKm(), billedKm,
                contract.schedule().getLast().dueDate(), contract.monthlyPayment());
        // lock the rows this invoice will void; the payoff is exactly their stored principal (design D5)
        List<Integer> voided = jdbc.queryForList("select installment from invoice where contract_id = ? "
                + "and kind = 'INSTALLMENT' and status = 'SCHEDULED' and due_date > ? order by installment for update",
                Integer.class, e.contractId(), ret.returnDate());
        List<ContractData.Row> matched = contract.schedule().stream().filter(r -> voided.contains(r.number())).toList();
        if (matched.size() != voided.size()) return true; // a silent undercount would bill too little (design D5)
        BigDecimal principal = matched.stream().map(ContractData.Row::principal).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
        BigDecimal penalty = principal.multiply(FinalCharge.PENALTY_RATE).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal damages = ret.damages().stream().map(FleetReturn.Damage::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal amount = c.excessCharge().add(damages)
                .add(c.lateReturnCharge() == null ? BigDecimal.ZERO : c.lateReturnCharge())
                .add(principal).add(penalty).setScale(2);
        boolean late = c.daysLate() > 0;
        LocalDate today = LocalDate.now(clock.withZone(BERLIN));
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version, return_id, return_date, months_of_use, "
                + "km_per_year, km_allowance, km_driven, km_excess, excess_charge, km_excess_billed, contract_end, days_late, monthly_payment, late_return_charge, "
                + "installments_voided, remaining_principal, termination_penalty) "
                + "values (?, ?, ?, ?, 'FINAL', ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing",
                id, e.contractId(), contract.customerId(), contract.customerName(), today,
                today.plusDays(FINAL_DUE_DAYS), amount, amount.signum() == 0 ? "PAID" : "ISSUED", today,
                Timestamp.from(clock.instant()), ret.id(), ret.returnDate(), c.monthsOfUse(), contract.kmPerYear(),
                c.kmAllowance(), c.kmDriven(), c.kmExcess(), c.excessCharge(),
                ((Number) swaps.get("n")).longValue() > 0 ? billedKm : null,
                late ? contract.schedule().getLast().dueDate() : null, late ? c.daysLate() : null,
                late ? contract.monthlyPayment() : null, c.lateReturnCharge(),
                voided.isEmpty() ? null : voided.size(), voided.isEmpty() ? null : principal,
                voided.isEmpty() ? null : penalty);
        if (inserted == 0) { // lost a race: the contract has its final invoice, answer with it
            var closing = jdbc.queryForMap("select id, kind from invoice where contract_id = ? and kind in ('FINAL', 'BUYOUT')",
                    e.contractId());
            if (!closing.get("kind").equals("FINAL")) return true; // a reply names only a FINAL invoice; the caller logs
            id = (UUID) closing.get("id");
        } else {
            for (int i = 0; i < ret.damages().size(); i++) {
                var d = ret.damages().get(i);
                jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) values (?, ?, ?, ?)",
                        id, i + 1, d.description(), d.amount());
            }
            // the version bump makes a concurrent job write fail and retry, as for cancel
            // exactly the rows locked above
            jdbc.update("update invoice set status = 'VOID', version = version + 1 where contract_id = ? "
                    + "and kind = 'INSTALLMENT' and installment = any (?)", e.contractId(),
                    voided.toArray(Integer[]::new));
        }
        outbox.event("FinalInvoiceIssued", e.contractId(), id);
        return false;
    }

    /** True when the event needs no reads: it was handled before, or the contract already has its buyout invoice (reply again). */
    @Transactional
    boolean boughtOutKnown(ContractEvent e) {
        if (jdbc.queryForObject("select exists (select 1 from processed_event where event_id = ?)", Boolean.class,
                e.eventId())) {
            return true;
        }
        List<UUID> existing = jdbc.queryForList("select id from invoice where contract_id = ? and kind = 'BUYOUT'",
                UUID.class, e.contractId());
        if (existing.isEmpty()) return false;
        if (dedupe(e)) outbox.event("FinalInvoiceIssued", e.contractId(), existing.getFirst());
        return true;
    }

    /**
     * The buyout invoice, the voiding and the reply in one transaction (design D3, D8); {@code contract} is null for a
     * skipped read and was checked by the caller otherwise. Returns true when this call recorded a skip (the caller
     * logs it): a null contract, locked installments that do not match the schedule, or a closing invoice of the other
     * kind. False for a duplicate event.
     */
    @Transactional
    boolean boughtOut(ContractEvent e, ContractData contract) {
        if (!dedupe(e)) return false;
        if (contract == null) return true;
        balances.lock(e.contractId()); // before the installment rows, as every handler (design D8)
        LocalDate date = contract.buyoutDate();
        List<Integer> voided = jdbc.queryForList("select installment from invoice where contract_id = ? "
                + "and kind = 'INSTALLMENT' and status = 'SCHEDULED' and due_date > ? order by installment for update",
                Integer.class, e.contractId(), date);
        List<ContractData.Row> matched = contract.schedule().stream().filter(r -> voided.contains(r.number())).toList();
        if (matched.size() != voided.size()) return true; // a silent undercount would bill too little (design D5)
        BigDecimal principal = matched.stream().map(ContractData.Row::principal).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
        LocalDate end = contract.schedule().getLast().dueDate();
        BigDecimal rent = FinalCharge.rent(end, date, contract.monthlyPayment());
        BigDecimal amount = contract.residualValue().add(principal).add(rent == null ? BigDecimal.ZERO : rent).setScale(2);
        LocalDate today = LocalDate.now(clock.withZone(BERLIN));
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version, buyout_date, residual_value, "
                + "installments_voided, remaining_principal, contract_end, days_late, monthly_payment, late_return_charge) "
                + "values (?, ?, ?, ?, 'BUYOUT', ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing",
                id, e.contractId(), contract.customerId(), contract.customerName(), today,
                today.plusDays(FINAL_DUE_DAYS), amount, amount.signum() == 0 ? "PAID" : "ISSUED", today,
                Timestamp.from(clock.instant()), date, contract.residualValue(),
                voided.isEmpty() ? null : voided.size(), voided.isEmpty() ? null : principal,
                rent == null ? null : end, rent == null ? null : (int) ChronoUnit.DAYS.between(end, date),
                rent == null ? null : contract.monthlyPayment(), rent);
        if (inserted == 0) { // lost a race: reply with the existing buyout invoice, never with a FINAL one
            var closing = jdbc.queryForMap("select id, kind from invoice where contract_id = ? and kind in ('FINAL', 'BUYOUT')",
                    e.contractId());
            if (!closing.get("kind").equals("BUYOUT")) return true;
            id = (UUID) closing.get("id");
        } else {
            jdbc.update("update invoice set status = 'VOID', version = version + 1 where contract_id = ? "
                    + "and kind = 'INSTALLMENT' and installment = any (?)", e.contractId(),
                    voided.toArray(Integer[]::new));
        }
        outbox.event("FinalInvoiceIssued", e.contractId(), id);
        return false;
    }

    /** True when the event needs no reads: it was handled before, or its swap already has an invoice. */
    @Transactional
    boolean swappedKnown(ContractEvent e) {
        if (jdbc.queryForObject("select exists (select 1 from processed_event where event_id = ?)", Boolean.class,
                e.eventId())) {
            return true;
        }
        if (!jdbc.queryForObject("select exists (select 1 from invoice where swap_id = ?)", Boolean.class, e.swapId())) {
            return false;
        }
        dedupe(e);
        return true;
    }

    /**
     * The swap invoice in one transaction; both arguments are null for a skipped read (the dedupe row is still
     * written). Nothing is stored when the amount is 0.00. Swaps and returns of one contract run one after the other
     * through the balance row lock (design D8).
     */
    @Transactional
    boolean swapped(ContractEvent e, ContractData contract, FleetSwap swap) {
        if (!dedupe(e)) return false;
        if (contract == null || swap == null) return true; // the caller logs the skip
        balances.lock(e.contractId());
        var swaps = jdbc.queryForMap("select coalesce(sum(km_excess), 0) as km from invoice "
                + "where contract_id = ? and kind = 'SWAP'", e.contractId());
        int billedKm = ((Number) swaps.get("km")).intValue();
        FinalCharge.Charge c = FinalCharge.compute(contract.startDate(), swap.swapDate(), contract.kmPerYear(),
                swap.startKm(), swap.odometerKm(), swap.priorKm(), billedKm, swap.swapDate(), null);
        BigDecimal damages = swap.damages().stream().map(FleetReturn.Damage::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal amount = c.excessCharge().add(damages).setScale(2);
        if (amount.signum() == 0) return false;
        LocalDate today = LocalDate.now(clock.withZone(BERLIN));
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, "
                + "due_date, amount, status, issued_on, created_at, version, swap_id, swap_date, months_of_use, "
                + "km_per_year, km_allowance, km_driven, km_excess, excess_charge, km_excess_billed) "
                + "values (?, ?, ?, ?, 'SWAP', ?, ?, ?, 'ISSUED', ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing",
                id, e.contractId(), contract.customerId(), contract.customerName(), today, today.plusDays(FINAL_DUE_DAYS),
                amount, today, Timestamp.from(clock.instant()), swap.id(), swap.swapDate(), c.monthsOfUse(),
                contract.kmPerYear(), c.kmAllowance(), c.kmDriven(), c.kmExcess(), c.excessCharge(), billedKm);
        if (inserted == 0) return false;
        for (int i = 0; i < swap.damages().size(); i++) {
            var d = swap.damages().get(i);
            jdbc.update("insert into invoice_damage (invoice_id, position, description, amount) values (?, ?, ?, ?)",
                    id, i + 1, d.description(), d.amount());
        }
        return false;
    }

    private boolean dedupe(ContractEvent e) {
        return processed.markProcessed(e.eventId());
    }
}
