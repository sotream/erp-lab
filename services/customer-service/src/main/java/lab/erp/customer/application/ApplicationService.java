package lab.erp.customer.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;
import lab.erp.customer.customer.CustomerRepository;
import lab.erp.customer.fleet.FleetClient;
import lab.erp.customer.scoring.Scoring;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.BindException;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.web.ErrorResponseException;

/** Not transactional as a whole: the Fleet call must run outside a database transaction (design D3). */
@Service
class ApplicationService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ApplicationRepository repo;
    private final CustomerRepository customers;
    private final FleetClient fleet;
    private final Clock clock;

    ApplicationService(ApplicationRepository repo, CustomerRepository customers, FleetClient fleet, Clock clock) {
        this.repo = repo;
        this.customers = customers;
        this.fleet = fleet;
        this.clock = clock;
    }

    /** Fields are already validated. Order: customer, Fleet, down payment, insert. */
    ApplicationResponse submit(ApplicationRequest r) throws BindException {
        UUID customerId = UUID.fromString(r.customerId());
        UUID vehicleId = UUID.fromString(r.vehicleId());
        var errors = new DirectFieldBindingResult(r, "application");

        var customer = customers.findById(customerId).orElse(null);
        if (customer == null) {
            errors.rejectValue("customerId", "unknown", "no such customer");
            throw new BindException(errors);
        }
        var vehicle = fleet.find(vehicleId).orElse(null);
        if (vehicle == null) {
            errors.rejectValue("vehicleId", "unknown", "no such vehicle");
            throw new BindException(errors);
        }
        if (!"IN_STOCK".equals(vehicle.status())) {
            throw problem(HttpStatus.CONFLICT, "The vehicle is not in stock");
        }
        if (r.downPayment().compareTo(vehicle.listPrice()) > 0) {
            errors.rejectValue("downPayment", "max", "must not exceed the list price");
            throw new BindException(errors);
        }

        var s = Scoring.score(customer.kind(), vehicle.listPrice(), r.downPayment(), r.termMonths(),
                r.monthlyIncome(), r.monthlyObligations());
        var a = new Application(newId());
        a.customerId = customerId;
        a.vehicleId = vehicle.id() != null ? vehicle.id() : vehicleId;
        a.vin = vehicle.vin();
        a.make = vehicle.make();
        a.model = vehicle.model();
        a.listPrice = vehicle.listPrice();
        a.termMonths = r.termMonths();
        a.downPayment = r.downPayment();
        a.monthlyIncome = r.monthlyIncome();
        a.monthlyObligations = r.monthlyObligations();
        a.paymentEstimate = s.estimate();
        a.burden = s.burden();
        a.score = s.score();
        a.status = s.status();
        a.reasons = s.reasons();
        a.submittedAt = clock.instant();
        return ApplicationResponse.of(repo.saveAndFlush(a));
    }

    @Transactional
    ApplicationResponse decide(String id, DecisionRequest d, String user) {
        Application a = load(id);
        if (!d.version().equals(a.version)) throw problem(HttpStatus.CONFLICT, "The application was changed");
        if (a.status != ApplicationStatus.IN_REVIEW) throw problem(HttpStatus.CONFLICT, "The application is not in review");
        a.status = ApplicationStatus.valueOf(d.decision());
        a.decisionReason = d.reason();
        a.decidedBy = user;
        a.decidedAt = clock.instant();
        try {
            return ApplicationResponse.of(repo.saveAndFlush(a));
        } catch (ObjectOptimisticLockingFailureException e) {
            throw problem(HttpStatus.CONFLICT, "The application was changed");
        }
    }

    @Transactional(readOnly = true)
    ApplicationResponse get(String id) {
        return ApplicationResponse.of(load(id));
    }

    @Transactional(readOnly = true)
    ApplicationPage list(ApplicationStatus status, UUID customerId, int page, int size) {
        var paging = PageRequest.of(page, size, Sort.by(Sort.Order.desc("submittedAt"), Sort.Order.asc("id")));
        var result = repo.find(status, customerId, paging);
        return new ApplicationPage(result.map(ApplicationResponse::of).getContent(), page, size,
                result.getTotalElements());
    }

    private Application load(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw problem(HttpStatus.BAD_REQUEST, "Application id must be a UUID");
        }
        return repo.findById(uuid).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "No such application"));
    }

    private static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }

    /** UUID v7: 48-bit millisecond timestamp, then random bits, so ids sort by time. */
    private UUID newId() {
        long ms = clock.millis();
        long msb = (ms << 16) | 0x7000 | RANDOM.nextInt(0x1000);
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
