package lab.erp.fleet.vehicle;

import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import tools.jackson.databind.DatabindException;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Turns validation failures into problem+json with a per-field list. The rest is Spring's own problem details. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ApiExceptionHandler {

    @ExceptionHandler(BindException.class)
    ProblemDetail invalid(BindException e) {
        return badRequest(e.getFieldErrors().stream()
                .map(f -> error(f.getField(), f.getDefaultMessage()))
                .toList());
    }

    /** A query parameter that breaks a constraint, such as size=500. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail invalid(HandlerMethodValidationException e) {
        return badRequest(e.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(m -> error(r.getMethodParameter().getParameterName(), m.getDefaultMessage())))
                .toList());
    }

    /** A query parameter that does not convert, such as status=PARKED. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail invalid(MethodArgumentTypeMismatchException e) {
        return badRequest(List.of(error(e.getName(), "invalid value")));
    }

    /** Malformed JSON or a wrong type, such as 1.5 for an integer. Names the field when Jackson knows the path. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof DatabindException d && !d.getPath().isEmpty()
                && d.getPath().getLast().getPropertyName() != null) {
            return badRequest(List.of(error(d.getPath().getLast().getPropertyName(), "invalid value")));
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    /** Two transactions passed the version check at once; the loser is stale. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ProblemDetail stale(ObjectOptimisticLockingFailureException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Vehicle was changed by someone else. Reload and retry");
    }

    private static Map<String, String> error(String field, String message) {
        return Map.of("field", String.valueOf(field), "message", String.valueOf(message));
    }

    private static ProblemDetail badRequest(List<Map<String, String>> errors) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request");
        p.setProperty("errors", errors);
        return p;
    }
}
