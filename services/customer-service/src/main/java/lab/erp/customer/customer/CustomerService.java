package lab.erp.customer.customer;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

@Service
@Transactional
class CustomerService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final CustomerRepository repo;
    private final Clock clock;

    CustomerService(CustomerRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    Customer register(CustomerRequest r) {
        try {
            // the unique indexes on email_key and registration_key are the source of truth, also under concurrency
            return repo.saveAndFlush(new Customer(newId(), r, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            if (!(e.getCause() instanceof ConstraintViolationException c) || !"23505".equals(c.getSQLState())) {
                throw e;
            }
            // no values in the message: it must not reveal an existing customer
            throw problem(HttpStatus.CONFLICT, "A customer with this email or registration number already exists");
        }
    }

    @Transactional(readOnly = true)
    Customer get(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw problem(HttpStatus.BAD_REQUEST, "Customer id must be a UUID");
        }
        return repo.findById(uuid).orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "No such customer"));
    }

    @Transactional(readOnly = true)
    CustomerPage list(String q, int page, int size) {
        var paging = PageRequest.of(page, size, Sort.by("sortName", "id"));
        var result = q == null || q.isBlank()
                ? repo.findAll(paging)
                : repo.search("%" + q.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%", paging);
        return new CustomerPage(result.map(CustomerResponse::of).getContent(), page, size, result.getTotalElements());
    }

    static ErrorResponseException problem(HttpStatus status, String detail) {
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
