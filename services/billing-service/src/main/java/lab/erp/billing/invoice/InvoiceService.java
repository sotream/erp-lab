package lab.erp.billing.invoice;

import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lab.erp.billing.web.FieldErrorsException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

/** Design D8 and D9. Plain SQL with a version check, like the job, so payments and the job exclude each other. */
@Service
class InvoiceService {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final String COLS = "id, contract_id, customer_id, customer_name, kind, installment, installments, "
            + "issue_date, due_date, amount, late_fees, paid, fees_waived, status, issued_on, version, credited";

    private static final RowMapper<InvoiceResponse> ROW = (rs, i) -> {
        BigDecimal amount = rs.getBigDecimal("amount");
        BigDecimal fees = rs.getBigDecimal("late_fees");
        BigDecimal paid = rs.getBigDecimal("paid");
        BigDecimal waived = rs.getBigDecimal("fees_waived");
        return new InvoiceResponse(rs.getObject("id", UUID.class), rs.getObject("contract_id", UUID.class),
                rs.getObject("customer_id", UUID.class), rs.getString("customer_name"), rs.getString("kind"),
                rs.getObject("installment", Integer.class), rs.getObject("installments", Integer.class),
                rs.getObject("issue_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class), amount, fees, paid, amount.add(fees).subtract(waived).subtract(paid),
                rs.getString("status"), rs.getObject("issued_on", LocalDate.class), rs.getLong("version"), null, null, null, null,
                rs.getBigDecimal("credited"), null, null, null, null, null);
    };

    private final JdbcTemplate jdbc;
    private final Validator validator;
    private final Clock clock;
    private final CreditBalance balances;

    InvoiceService(JdbcTemplate jdbc, Validator validator, Clock clock, CreditBalance balances) {
        this.jdbc = jdbc;
        this.validator = validator;
        this.clock = clock;
        this.balances = balances;
    }

    @Transactional(readOnly = true)
    InvoicePage list(InvoiceStatus status, UUID contractId, UUID customerId, int page, int size) {
        StringBuilder where = new StringBuilder(" where true");
        List<Object> args = new ArrayList<>();
        if (status != null) { where.append(" and status = ?"); args.add(status.name()); }
        if (contractId != null) { where.append(" and contract_id = ?"); args.add(contractId); }
        if (customerId != null) { where.append(" and customer_id = ?"); args.add(customerId); }
        Long total = jdbc.queryForObject("select count(*) from invoice" + where, Long.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        List<InvoiceResponse> items = jdbc.query("select " + COLS + " from invoice" + where
                + " order by due_date, id limit ? offset ?", ROW, args.toArray());
        return new InvoicePage(items, page, size, total);
    }

    @Transactional(readOnly = true)
    InvoiceResponse get(UUID id, boolean seesReason) {
        return detail(id, seesReason);
    }

    /** Design D2 to D5: 422, 404, 409 (stale version, not OVERDUE, no fees, or already waived). */
    @Transactional
    InvoiceResponse waive(UUID id, WaiverRequest r, String user) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);

        InvoiceResponse inv = jdbc.query("select " + COLS + " from invoice where id = ?", ROW, id).stream()
                .findFirst().orElseThrow(InvoiceService::notFound);
        if (r.version() != inv.version() || !inv.status().equals("OVERDUE") || inv.lateFees().signum() <= 0) {
            throw waiverConflict();
        }
        BigDecimal waived = inv.lateFees().min(inv.outstanding());
        boolean settled = waived.compareTo(inv.outstanding()) == 0;
        int n = jdbc.update("update invoice set fees_waived = ?, waiver_reason = ?, waived_by = ?, waived_at = ?, "
                + "status = ?, version = version + 1 where id = ? and version = ? and waived_at is null",
                waived, r.reason(), user, java.sql.Timestamp.from(clock.instant()), settled ? "PAID" : "OVERDUE",
                id, r.version());
        if (n == 0) throw waiverConflict();
        return detail(id, true);
    }

    /** Design D6: 422 fields, 404, 409 stale version, 422 amount above creditable; lock order balance, then invoice. */
    @Transactional
    InvoiceResponse credit(UUID id, CreditNoteRequest r, String user) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);

        InvoiceResponse inv = jdbc.query("select " + COLS + " from invoice where id = ?", ROW, id).stream()
                .findFirst().orElseThrow(InvoiceService::notFound);
        if (r.version() != inv.version()) throw creditConflict();
        if (r.amount().compareTo(creditable(id)) > 0) {
            throw new FieldErrorsException(Map.of("amount", "must not exceed the creditable amount"));
        }
        balances.lock(inv.contractId());
        int n = jdbc.update("update invoice set credited = credited + ?, version = version + 1 where id = ? "
                + "and version = ? and status = 'PAID' and credited + ? <= paid - allocated",
                r.amount(), id, r.version(), r.amount());
        if (n == 0) throw creditConflict();
        jdbc.update("insert into credit_note (id, invoice_id, contract_id, amount, reason, issued_by, issued_at) "
                + "select ?, id, contract_id, ?, ?, ?, ? from invoice where id = ?", UUID.randomUUID(), r.amount(),
                r.reason(), user, java.sql.Timestamp.from(clock.instant()), id);
        balances.add(inv.contractId(), r.amount());
        balances.apply(inv.contractId(), LocalDate.now(clock.withZone(BERLIN)));
        return detail(id, true);
    }

    private BigDecimal creditable(UUID id) {
        return jdbc.queryForObject("select case when status = 'PAID' then paid - allocated - credited else 0.00 end "
                + "from invoice where id = ?", BigDecimal.class, id);
    }

    /** 422 on the fields, 404, 409 (stale version or a status that takes no payment), 422 on date and amount. */
    @Transactional
    InvoiceResponse pay(UUID id, PaymentRequest r, String user) {
        LocalDate today = LocalDate.now(clock.withZone(BERLIN));
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (r.paidOn() != null && r.paidOn().isAfter(today)) errors.put("paidOn", "must not be in the future");
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);

        InvoiceResponse inv = jdbc.query("select " + COLS + " from invoice where id = ?", ROW, id).stream()
                .findFirst().orElseThrow(InvoiceService::notFound);
        if (r.version() != inv.version() || !(inv.status().equals("ISSUED") || inv.status().equals("OVERDUE"))) {
            throw conflict();
        }
        if (r.paidOn().isBefore(inv.issueDate())) errors.put("paidOn", "must not be before the issue date");
        if (r.amount().compareTo(inv.outstanding()) > 0) errors.put("amount", "must not exceed the outstanding amount");
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);

        boolean settled = r.amount().compareTo(inv.outstanding()) == 0;
        int n = jdbc.update("update invoice set paid = paid + ?, status = ?, version = version + 1 "
                + "where id = ? and version = ?", r.amount(), settled ? "PAID" : inv.status(), id, r.version());
        if (n == 0) throw conflict();
        jdbc.update("insert into invoice_payment (id, invoice_id, amount, paid_on, recorded_by, recorded_at) "
                + "values (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), id, r.amount(), r.paidOn(), user,
                java.sql.Timestamp.from(clock.instant()));
        return detail(id, true);
    }

    private InvoiceResponse detail(UUID id, boolean seesReason) {
        InvoiceResponse i = jdbc.query("select " + COLS + " from invoice where id = ?", ROW, id).stream()
                .findFirst().orElseThrow(InvoiceService::notFound);
        var payments = jdbc.query("select amount, paid_on, recorded_by, recorded_at, source from invoice_payment "
                + "where invoice_id = ? order by paid_on, recorded_at, id",
                (rs, n) -> new InvoiceResponse.Payment(rs.getBigDecimal(1), rs.getObject(2, LocalDate.class),
                        rs.getString(3), rs.getTimestamp(4).toInstant(), rs.getString(5)), id);
        var fees = jdbc.query("select fee_date, kind, amount from late_fee where invoice_id = ? "
                + "order by fee_date, (kind = 'ONE_OFF') desc",
                (rs, n) -> new InvoiceResponse.Fee(rs.getObject(1, LocalDate.class), rs.getString(2),
                        rs.getBigDecimal(3)), id);
        InvoiceResponse.FinalPart part = null;
        InvoiceResponse.SwapPart swap = null;
        boolean hasDamages = i.kind().equals("SWAP") || i.kind().equals("FINAL");
        var damages = !hasDamages ? List.<InvoiceResponse.Damage>of()
                : jdbc.query("select description, amount from invoice_damage where invoice_id = ? "
                + "order by position", (rs, n) -> new InvoiceResponse.Damage(rs.getString(1), rs.getBigDecimal(2)), id);
        BigDecimal total = damages.stream().map(InvoiceResponse.Damage::amount).reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2);
        if (i.kind().equals("SWAP")) {
            swap = jdbc.queryForObject("select swap_id, swap_date, months_of_use, km_per_year, km_allowance, km_driven, "
                    + "km_excess_billed, km_excess, excess_charge from invoice where id = ?",
                    (rs, n) -> new InvoiceResponse.SwapPart(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                            rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8),
                            FinalCharge.RATE_PER_KM, rs.getBigDecimal(9), damages, total), id);
        }
        if (i.kind().equals("FINAL")) {
            part = jdbc.queryForObject("select return_id, return_date, months_of_use, km_per_year, km_allowance, "
                    + "km_driven, km_excess, excess_charge, contract_end, days_late, monthly_payment, late_return_charge, installments_voided, remaining_principal, termination_penalty, km_excess_billed from invoice where id = ?",
                    (rs, n) -> new InvoiceResponse.FinalPart(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                            rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), (Integer) rs.getObject(16), FinalCharge.RATE_PER_KM,
                            rs.getBigDecimal(8), damages, total,
                            rs.getObject(9, LocalDate.class) == null ? null : new InvoiceResponse.LateReturn(
                                    rs.getObject(9, LocalDate.class), rs.getInt(10), rs.getBigDecimal(11), rs.getBigDecimal(12)),
                            rs.getObject(13) == null ? null : new InvoiceResponse.EarlyTermination(rs.getInt(13),
                                    rs.getBigDecimal(14), FinalCharge.PENALTY_RATE, rs.getBigDecimal(15))), id);
        }
        InvoiceResponse.BuyoutPart buyout = !i.kind().equals("BUYOUT") ? null
                : jdbc.queryForObject("select buyout_date, residual_value, installments_voided, remaining_principal, "
                + "contract_end, days_late, monthly_payment, late_return_charge from invoice where id = ?",
                (rs, n) -> new InvoiceResponse.BuyoutPart(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2),
                        (Integer) rs.getObject(3), rs.getBigDecimal(4), rs.getObject(5, LocalDate.class),
                        (Integer) rs.getObject(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), id);
        InvoiceResponse.Waiver waiver = jdbc.query("select fees_waived, waiver_reason, waived_by, waived_at from invoice "
                + "where id = ? and waived_at is not null", (rs, n) -> new InvoiceResponse.Waiver(rs.getBigDecimal(1),
                seesReason ? rs.getString(2) : null, rs.getString(3), rs.getTimestamp(4).toInstant()), id)
                .stream().findFirst().orElse(null);
        var notes = jdbc.query("select amount, reason, issued_by, issued_at from credit_note where invoice_id = ? "
                + "order by issued_at, id", (rs, n) -> new InvoiceResponse.CreditNote(rs.getBigDecimal(1),
                seesReason ? rs.getString(2) : null, rs.getString(3), rs.getTimestamp(4).toInstant()), id);
        BigDecimal balance = jdbc.queryForObject("select coalesce((select balance from credit_balance "
                + "where contract_id = ?), 0.00)", BigDecimal.class, i.contractId());
        return new InvoiceResponse(i.id(), i.contractId(), i.customerId(), i.customerName(), i.kind(), i.installment(),
                i.installments(), i.issueDate(), i.dueDate(), i.amount(), i.lateFees(), i.paid(), i.outstanding(),
                i.status(), i.issuedOn(), i.version(), payments, fees, part, waiver, i.credited(), creditable(id),
                notes, balance, swap, buyout);
    }

    private static ErrorResponseException notFound() {
        return new ErrorResponseException(HttpStatus.NOT_FOUND,
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Invoice not found"), null);
    }

    private static ErrorResponseException conflict() {
        return new ErrorResponseException(HttpStatus.CONFLICT, ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The invoice was changed or takes no payment"), null);
    }

    private static ErrorResponseException creditConflict() {
        return new ErrorResponseException(HttpStatus.CONFLICT, ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The invoice was changed"), null);
    }

    private static ErrorResponseException waiverConflict() {
        return new ErrorResponseException(HttpStatus.CONFLICT, ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "The invoice was changed or has no late fees to waive"), null);
    }
}
