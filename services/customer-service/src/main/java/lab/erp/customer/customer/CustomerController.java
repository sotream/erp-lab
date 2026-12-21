package lab.erp.customer.customer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/customers")
class CustomerController {

    private static final LocalDate EARLIEST = LocalDate.of(1900, 1, 1);

    private final CustomerService service;
    private final Clock clock;

    CustomerController(CustomerService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<CustomerResponse> register(@Valid @RequestBody CustomerRequest r, BindingResult errors)
            throws BindException {
        if (r.kind() == CustomerKind.PERSON) {
            require(errors, "firstName", r.firstName());
            require(errors, "lastName", r.lastName());
            require(errors, "dateOfBirth", r.dateOfBirth());
            forbid(errors, "companyName", r.companyName());
            forbid(errors, "registrationNumber", r.registrationNumber());
            LocalDate dob = r.dateOfBirth();
            // "today" is the clock's date, which is UTC in production
            if (dob != null && !dob.isAfter(EARLIEST)) {
                errors.rejectValue("dateOfBirth", "min", "must be after 1900-01-01");
            } else if (dob != null && dob.plusYears(18).isAfter(LocalDate.now(clock))) {
                errors.rejectValue("dateOfBirth", "min", "must be at least 18 years ago");
            }
        } else if (r.kind() == CustomerKind.COMPANY) {
            require(errors, "companyName", r.companyName());
            require(errors, "registrationNumber", r.registrationNumber());
            forbid(errors, "firstName", r.firstName());
            forbid(errors, "lastName", r.lastName());
            forbid(errors, "dateOfBirth", r.dateOfBirth());
        }
        if (errors.hasErrors()) throw new BindException(errors);
        CustomerResponse body = CustomerResponse.of(service.register(r));
        return ResponseEntity.created(URI.create("/api/customers/" + body.id())).body(body);
    }

    private static void require(BindingResult errors, String field, Object value) {
        if (value == null && !errors.hasFieldErrors(field)) errors.rejectValue(field, "required", "is required");
    }

    private static void forbid(BindingResult errors, String field, Object value) {
        if (value != null) errors.rejectValue(field, "forbidden", "is not allowed for this kind");
    }

    @GetMapping("/{id}")
    CustomerResponse get(@PathVariable String id) {
        return CustomerResponse.of(service.get(id));
    }

    @GetMapping
    CustomerPage list(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(q, page, size);
    }
}
