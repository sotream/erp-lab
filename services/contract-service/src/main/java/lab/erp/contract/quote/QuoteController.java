package lab.erp.contract.quote;

import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import lab.erp.contract.config.ContractsProperties;
import lab.erp.contract.web.FieldErrorsException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class QuoteController {

    private final Validator validator;
    private final Clock clock;
    private final ContractsProperties props;

    QuoteController(Validator validator, Clock clock, ContractsProperties props) {
        this.validator = validator;
        this.clock = clock;
        this.props = props;
    }

    @PostMapping("/api/quotes")
    Calculator.Quote quote(@RequestBody QuoteRequest q) {
        Map<String, String> errors = new TreeMap<>();
        validator.validate(q).forEach(v -> errors.put(v.getPropertyPath().toString(), v.getMessage()));
        LocalDate today = LocalDate.now(clock);
        if (q.startDate() != null && q.startDate().isBefore(today)) {
            errors.put("startDate", "must not be in the past");
        } else if (q.startDate() != null && q.startDate().isAfter(today.plusYears(5))) {
            errors.put("startDate", "must not be more than 5 years ahead");
        }
        if (q.kmPerYear() != null && q.kmPerYear() % 5000 != 0) {
            errors.put("kmPerYear", "must be a multiple of 5000");
        }
        if (errors.isEmpty()) {
            BigDecimal residual = q.listPrice().multiply(q.residualPercent());
            if (q.downPayment().multiply(BigDecimal.valueOf(100)).add(residual).compareTo(q.listPrice().multiply(BigDecimal.valueOf(100))) >= 0) {
                errors.put("downPayment", "down payment plus residual value must be less than the list price");
            }
        }
        if (!errors.isEmpty()) throw new FieldErrorsException(errors);
        LocalDate start = q.startDate() != null ? q.startDate() : today.plusMonths(1).withDayOfMonth(1);
        return Calculator.quote(q.listPrice(), q.downPayment(), q.termMonths(), q.residualPercent().intValueExact(),
                props.annualRate(), start);
    }
}
