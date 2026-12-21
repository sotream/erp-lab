package lab.erp.contract.contract;

import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lab.erp.contract.config.ContractsProperties;
import lab.erp.contract.customers.CustomerServiceClient;
import lab.erp.contract.messaging.Outbox;
import lab.erp.contract.quote.Calculator;
import lab.erp.contract.web.FieldErrorsException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

@Service
class ContractService {

    private final ContractRepository repo;
    private final CustomerServiceClient customers;
    private final Validator validator;
    private final Clock clock;
    private final ContractsProperties props;
    private final Outbox outbox;

    ContractService(ContractRepository repo, CustomerServiceClient customers, Validator validator, Clock clock,
                    ContractsProperties props, Outbox outbox) {
        this.repo = repo;
        this.customers = customers;
        this.validator = validator;
        this.clock = clock;
        this.props = props;
        this.outbox = outbox;
    }

    /** Fixed check order (design D3). No transaction here: the lookups must not hold a connection. */
    ContractResponse prepare(PrepareRequest r, String user) {
        LocalDate today = LocalDate.now(clock);
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (r.startDate() != null && r.startDate().isBefore(today)) errors.put("startDate", "must not be in the past");
        else if (r.startDate() != null && r.startDate().isAfter(today.plusYears(5))) {
            errors.put("startDate", "must not be more than 5 years ahead");
        }
        if (r.kmPerYear() != null && r.kmPerYear() % 5000 != 0) errors.put("kmPerYear", "must be a multiple of 5000");
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);

        var app = customers.application(r.applicationId())
                .orElseThrow(() -> new FieldErrorsException(Map.of("applicationId", "application not found")));
        var customer = customers.customer(app.customerId());
        if (!"APPROVED".equals(app.status())
                || repo.existsByApplicationIdAndStatusNot(app.id(), ContractStatus.CANCELLED)) {
            throw conflict("The application cannot be turned into a contract");
        }
        BigDecimal price = app.vehicle().listPrice();
        BigDecimal pct = r.residualPercent();
        if (app.downPayment().multiply(BigDecimal.valueOf(100)).add(price.multiply(pct))
                .compareTo(price.multiply(BigDecimal.valueOf(100))) >= 0) {
            throw new FieldErrorsException(Map.of("residualPercent",
                    "down payment plus residual value must be less than the list price"));
        }
        LocalDate start = r.startDate() != null ? r.startDate() : today.plusMonths(1).withDayOfMonth(1);
        var q = Calculator.quote(price, app.downPayment(), app.termMonths(), pct.intValueExact(),
                props.annualRate(), start);

        Contract c = new Contract(UUID.randomUUID());
        c.applicationId = app.id();
        c.customerId = app.customerId();
        c.customerName = customer.displayName();
        c.vehicleId = app.vehicle().id();
        c.vin = app.vehicle().vin();
        c.make = app.vehicle().make();
        c.model = app.vehicle().model();
        c.listPrice = money(price);
        c.termMonths = app.termMonths();
        c.downPayment = money(app.downPayment());
        c.residualPercent = pct.intValueExact();
        c.residualValue = q.residualValue();
        c.kmPerYear = r.kmPerYear();
        c.annualRate = q.annualRate();
        c.monthlyPayment = q.monthlyPayment();
        c.totalPayments = q.totalPayments();
        c.totalInterest = q.totalInterest();
        c.startDate = start;
        c.status = ContractStatus.DRAFT;
        c.createdBy = user;
        c.createdAt = clock.instant();
        c.schedule = q.schedule().stream()
                .map(x -> new ScheduleRow(x.number(), x.dueDate(), x.payment(), x.interest(), x.principal(), x.balance()))
                .toList();
        try {
            repo.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            // a parallel prepare won the partial unique index; the message carries row details, so it is dropped
            if (e.getCause() instanceof org.hibernate.exception.ConstraintViolationException v
                    && "23505".equals(v.getSQLState()) && "contract_application_live_idx".equals(v.getConstraintName())) {
                throw conflict("The application cannot be turned into a contract");
            }
            throw e;
        }
        return ContractResponse.of(c, true);
    }

    @Transactional(readOnly = true)
    ContractResponse get(UUID id) {
        return repo.findById(id).map(c -> ContractResponse.of(c, true))
                .orElseThrow(ContractService::notFound);
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.UNNECESSARY);
    }

    private static ErrorResponseException conflict(String detail) {
        return new ErrorResponseException(HttpStatus.CONFLICT,
                ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail), null);
    }

    @Transactional(readOnly = true)
    ContractPage list(ContractStatus status, UUID customerId, UUID applicationId, int page, int size) {
        var p = repo.find(status, customerId, applicationId, PageRequest.of(page, size));
        return new ContractPage(p.map(c -> ContractResponse.of(c, false)).toList(), page, size, p.getTotalElements());
    }

    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private LocalDate today() {
        return LocalDate.now(clock.withZone(BERLIN));
    }

    /** 422 on the version, 404, then 409 for a stale version, a contract that is not a draft, or a past start. */
    @Transactional
    ContractResponse sign(UUID id, SignRequest r, String user) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);
        Contract c = repo.findById(id).orElseThrow(ContractService::notFound);
        if (!r.version().equals(c.version) || c.status != ContractStatus.DRAFT || c.startDate.isBefore(today())) {
            throw conflict("The contract was changed, is not a draft, or starts in the past");
        }
        c.status = ContractStatus.SIGNING;
        c.signedBy = user;
        c.signedAt = clock.instant();
        try {
            repo.saveAndFlush(c);
        } catch (OptimisticLockingFailureException e) {
            throw conflict("The contract was changed, is not a draft, or starts in the past");
        }
        outbox.reserve(c.id, c.vehicleId, c.startDate);
        return ContractResponse.of(c, true);
    }

    /** 422 on the version, 404, then 409 for a stale version, a contract that is not SIGNED, or a date before the window. */
    @Transactional
    ContractResponse buyout(UUID id, BuyoutRequest r, String user) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);
        Contract c = repo.findById(id).orElseThrow(ContractService::notFound);
        LocalDate today = today();
        String msg = "The contract was changed, is not signed, or the buyout window has not started";
        if (!r.version().equals(c.version) || c.status != ContractStatus.SIGNED
                || today.isBefore(c.startDate.plusMonths(c.termMonths - 1))) {
            throw conflict(msg);
        }
        c.status = ContractStatus.BUYING_OUT;
        c.buyoutDate = today;
        c.buyoutRequestedBy = user;
        c.buyoutRequestedAt = clock.instant();
        try {
            repo.saveAndFlush(c);
        } catch (OptimisticLockingFailureException e) {
            throw conflict(msg);
        }
        outbox.sell(c.id, c.vehicleId, today);
        return ContractResponse.of(c, true);
    }

    /** 422 on the fields, then 404, then 409 for a stale version or a state that cannot be cancelled. */
    @Transactional
    ContractResponse cancel(UUID id, CancelRequest r, String user) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(r).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);
        Contract c = repo.findById(id).orElseThrow(ContractService::notFound);
        boolean cancellable = c.status == ContractStatus.DRAFT || c.status == ContractStatus.SIGNING
                || (c.status == ContractStatus.SIGNED && c.startDate.isAfter(today()));
        if (!r.version().equals(c.version) || !cancellable) {
            throw conflict("The contract was changed or cannot be cancelled");
        }
        boolean release = c.status != ContractStatus.DRAFT;
        boolean wasSigned = c.status == ContractStatus.SIGNED;
        c.status = ContractStatus.CANCELLED;
        c.cancelReason = r.reason().strip();
        c.cancelledBy = user;
        c.cancelledAt = clock.instant();
        try {
            repo.saveAndFlush(c);
        } catch (OptimisticLockingFailureException e) {
            throw conflict("The contract was changed or cannot be cancelled");
        }
        if (release) outbox.command("ReleaseVehicle", c.id, c.vehicleId);
        if (wasSigned) outbox.event("ContractCancelled", c.id);
        return ContractResponse.of(c, true);
    }

    private static ErrorResponseException notFound() {
        return new ErrorResponseException(HttpStatus.NOT_FOUND,
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Contract not found"), null);
    }
}
